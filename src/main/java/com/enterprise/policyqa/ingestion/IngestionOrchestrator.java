package com.enterprise.policyqa.ingestion;

import com.enterprise.policyqa.cache.CorpusEpochService;
import com.enterprise.policyqa.cache.PolicyCacheService;
import com.enterprise.policyqa.domain.IngestionJobRecord;
import com.enterprise.policyqa.domain.IngestionStage;
import com.enterprise.policyqa.domain.PolicyChunkDraft;
import com.enterprise.policyqa.domain.PolicyLifecycleStatus;
import com.enterprise.policyqa.domain.PolicyRecord;
import com.enterprise.policyqa.domain.PolicyVersionRecord;
import com.enterprise.policyqa.observability.PolicyQaMetrics;
import com.enterprise.policyqa.repository.IngestionJobRepository;
import com.enterprise.policyqa.repository.PolicyChunkRepository;
import com.enterprise.policyqa.repository.PolicyRepository;
import com.enterprise.policyqa.repository.PolicyVersionRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
public class IngestionOrchestrator {

    private static final Logger log = LoggerFactory.getLogger(IngestionOrchestrator.class);

    private final ObjectStoragePort objectStorage;
    private final PolicyDocumentRouter documentRouter;
    private final ClauseAwareChunker chunker;
    private final EmbeddingBatcher embeddingBatcher;
    private final PolicyRepository policyRepository;
    private final PolicyVersionRepository versionRepository;
    private final IngestionJobRepository jobRepository;
    private final PolicyChunkRepository chunkRepository;
    private final PolicyCacheService cacheService;
    private final CorpusEpochService epochService;
    private final TransactionTemplate txTemplate;
    private final PolicyQaMetrics metrics;

    public IngestionOrchestrator(
            ObjectStoragePort objectStorage,
            PolicyDocumentRouter documentRouter,
            ClauseAwareChunker chunker,
            EmbeddingBatcher embeddingBatcher,
            PolicyRepository policyRepository,
            PolicyVersionRepository versionRepository,
            IngestionJobRepository jobRepository,
            PolicyChunkRepository chunkRepository,
            PolicyCacheService cacheService,
            CorpusEpochService epochService,
            TransactionTemplate txTemplate,
            PolicyQaMetrics metrics
    ) {
        this.objectStorage = objectStorage;
        this.documentRouter = documentRouter;
        this.chunker = chunker;
        this.embeddingBatcher = embeddingBatcher;
        this.policyRepository = policyRepository;
        this.versionRepository = versionRepository;
        this.jobRepository = jobRepository;
        this.chunkRepository = chunkRepository;
        this.cacheService = cacheService;
        this.epochService = epochService;
        this.txTemplate = txTemplate;
        this.metrics = metrics;
    }

    @Async("ingestionExecutor")
    public void processAsync(
            IngestionJobRecord job,
            PolicyRecord policy,
            PolicyVersionRecord version,
            boolean autoActivate,
            boolean incremental
    ) {
        Optional<String> lockOpt;
        try {
            lockOpt = cacheService.tryAcquireIngestionLock(policy.id());
        } catch (RuntimeException ex) {
            failJob(job.id(), version.id(), "Could not acquire distributed lock: " + ex.getMessage());
            return;
        }
        if (lockOpt.isEmpty()) {
            failJob(job.id(), version.id(), "Another ingestion job is currently active for policy " + policy.policyCode());
            return;
        }
        String lockToken = lockOpt.get();

        try {
            // 1. PARSE
            updateStage(job.id(), IngestionStage.PARSE, 0, 0);
            byte[] rawBytes = objectStorage.load(version.storageUri());
            List<Document> parsedDocs = documentRouter.parse(
                    version.sourceFilename(), version.mimeType(), rawBytes
            );

            // 2. CHUNK
            updateStage(job.id(), IngestionStage.CHUNK, 0, 0);
            List<PolicyChunkDraft> chunks = chunker.chunk(
                    policy.policyCode(),
                    policy.title(),
                    version.versionNumber(),
                    version.effectiveFrom(),
                    parsedDocs
            );
            if (chunks.isEmpty()) {
                throw new IllegalStateException("No policy chunks produced from uploaded document");
            }

            // 3. EMBED
            updateStage(job.id(), IngestionStage.EMBED, chunks.size(), 0);
            List<float[]> embeddings = embeddingBatcher.embedWithIncrementalReuse(
                    policy.id(),
                    chunks,
                    incremental,
                    embeddedSoFar -> {
                        jobRepository.updateProgress(job.id(), IngestionStage.EMBED, chunks.size(), embeddedSoFar);
                        cacheService.publishJobStatus(job.id(), "RUNNING", "EMBED", embeddedSoFar, chunks.size());
                    }
            );

            // 4. STAGE
            updateStage(job.id(), IngestionStage.STAGE, chunks.size(), chunks.size());
            txTemplate.executeWithoutResult(status -> {
                chunkRepository.batchInsert(
                        policy.id(), version.id(), version.embeddingModel(), chunks, embeddings
                );
                versionRepository.markStaged(version.id(), chunks.size());
            });

            // 5. ACTIVATE (optional atomic pointer flip)
            if (autoActivate) {
                txTemplate.executeWithoutResult(status -> {
                    policyRepository.lockByIdForUpdate(policy.id());
                    versionRepository.markActiveAndSupersedeOthers(policy.id(), version.id());
                    policyRepository.updateActiveVersion(policy.id(), version.id());
                    epochService.bumpEpoch();
                });
            }

            jobRepository.markSucceeded(job.id(), chunks.size());
            cacheService.publishJobStatus(job.id(), "SUCCEEDED", "ACTIVATE", chunks.size(), chunks.size());
            metrics.recordIngestionJob("SUCCEEDED", "ACTIVATE");
            log.info("Ingestion succeeded for policy {} v{} ({} chunks, autoActivate={})",
                    policy.policyCode(), version.versionNumber(), chunks.size(), autoActivate);
        } catch (Exception ex) {
            log.error("Ingestion failed for job {} (policy {} v{}): {}",
                    job.id(), policy.policyCode(), version.versionNumber(), ex.getMessage(), ex);
            failJob(job.id(), version.id(), ex.getMessage());
        } finally {
            cacheService.releaseIngestionLock(policy.id(), lockToken);
        }
    }

    private void updateStage(UUID jobId, IngestionStage stage, int total, int embedded) {
        if (stage == IngestionStage.PARSE) {
            jobRepository.markRunning(jobId, stage);
        } else {
            jobRepository.updateProgress(jobId, stage, total, embedded);
        }
        cacheService.publishJobStatus(jobId, "RUNNING", stage.name(), embedded, total);
    }

    private void failJob(UUID jobId, UUID versionId, String message) {
        String safeMessage = (message == null || message.isBlank()) ? "Unknown ingestion failure" : message;
        if (safeMessage.length() > 2000) {
            safeMessage = safeMessage.substring(0, 2000);
        }
        jobRepository.markFailed(jobId, safeMessage);
        versionRepository.updateStatus(versionId, PolicyLifecycleStatus.FAILED);
        cacheService.publishJobStatus(jobId, "FAILED", "FAILED", 0, 0);
        metrics.recordIngestionJob("FAILED", "FAILED");
    }
}
