package com.enterprise.policyqa.ingestion;

import com.enterprise.policyqa.api.dto.PolicySummaryResponse;
import com.enterprise.policyqa.api.dto.PolicyUploadMetadata;
import com.enterprise.policyqa.api.dto.PolicyUploadResponse;
import com.enterprise.policyqa.cache.CorpusEpochService;
import com.enterprise.policyqa.cache.PolicyCacheService;
import com.enterprise.policyqa.config.PolicyQaProperties;
import com.enterprise.policyqa.domain.IngestionJobRecord;
import com.enterprise.policyqa.domain.PolicyLifecycleStatus;
import com.enterprise.policyqa.domain.PolicyRecord;
import com.enterprise.policyqa.domain.PolicyVersionRecord;
import com.enterprise.policyqa.repository.IngestionJobRepository;
import com.enterprise.policyqa.repository.PolicyRepository;
import com.enterprise.policyqa.repository.PolicyVersionRepository;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

@Service
public class PolicyLifecycleService {

    private final PolicyRepository policyRepository;
    private final PolicyVersionRepository versionRepository;
    private final IngestionJobRepository jobRepository;
    private final ObjectStoragePort objectStorage;
    private final IngestionOrchestrator orchestrator;
    private final CorpusEpochService epochService;
    private final PolicyCacheService cacheService;
    private final PolicyQaProperties.Embedding embeddingConfig;

    public PolicyLifecycleService(
            PolicyRepository policyRepository,
            PolicyVersionRepository versionRepository,
            IngestionJobRepository jobRepository,
            ObjectStoragePort objectStorage,
            IngestionOrchestrator orchestrator,
            CorpusEpochService epochService,
            PolicyCacheService cacheService,
            PolicyQaProperties properties
    ) {
        this.policyRepository = policyRepository;
        this.versionRepository = versionRepository;
        this.jobRepository = jobRepository;
        this.objectStorage = objectStorage;
        this.orchestrator = orchestrator;
        this.epochService = epochService;
        this.cacheService = cacheService;
        this.embeddingConfig = properties.embedding();
    }

    @Transactional
    public PolicyUploadResponse uploadNewVersion(
            String policyCode,
            MultipartFile file,
            PolicyUploadMetadata metadata
    ) throws IOException {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("Uploaded policy file must not be empty");
        }
        String normalizedCode = policyCode.trim().toUpperCase();
        String filename = (file.getOriginalFilename() == null || file.getOriginalFilename().isBlank())
                ? normalizedCode + ".bin"
                : file.getOriginalFilename();
        String mimeType = file.getContentType() != null ? file.getContentType() : "application/octet-stream";
        byte[] bytes = file.getBytes();
        String fileSha = HashingUtils.sha256Hex(bytes);

        PolicyRecord policy = policyRepository.upsertPolicy(
                normalizedCode, metadata.title().trim(), metadata.department().trim()
        );
        policyRepository.lockByIdForUpdate(policy.id());

        // Content-hash deduplication avoids redundant parsing & embedding cost.
        Optional<PolicyVersionRecord> existing = versionRepository.findExistingByHash(policy.id(), fileSha);
        if (existing.isPresent()) {
            PolicyVersionRecord ver = existing.get();
            return new PolicyUploadResponse(
                    policy.policyCode(),
                    policy.id(),
                    ver.id(),
                    ver.versionNumber(),
                    ver.lifecycleStatus(),
                    null,
                    true,
                    "Identical policy content already indexed; skipped re-embedding."
            );
        }

        String idempotencyKey = (metadata.idempotencyKey() != null && !metadata.idempotencyKey().isBlank())
                ? metadata.idempotencyKey().trim()
                : normalizedCode + ":" + fileSha;
        Optional<IngestionJobRecord> existingJob = jobRepository.findByIdempotencyKey(idempotencyKey);
        if (existingJob.isPresent()) {
            IngestionJobRecord job = existingJob.get();
            PolicyVersionRecord ver = versionRepository.findById(job.policyVersionId()).orElseThrow();
            return new PolicyUploadResponse(
                    policy.policyCode(),
                    policy.id(),
                    ver.id(),
                    ver.versionNumber(),
                    ver.lifecycleStatus(),
                    job.id(),
                    true,
                    "Ingestion job already registered for idempotency key."
            );
        }

        int versionNumber = versionRepository.nextVersionNumber(policy.id());
        String storageUri = objectStorage.store(
                policy.policyCode(), versionNumber, filename, new ByteArrayInputStream(bytes)
        );
        PolicyVersionRecord version = versionRepository.insert(
                policy.id(),
                versionNumber,
                PolicyLifecycleStatus.INGESTING,
                filename,
                mimeType,
                storageUri,
                fileSha,
                metadata.effectiveFromOrToday(),
                metadata.effectiveTo(),
                embeddingConfig.modelName(),
                embeddingConfig.dimensions(),
                metadata.uploadedByOrSystem()
        );
        IngestionJobRecord job = jobRepository.create(version.id(), idempotencyKey);
        cacheService.publishJobStatus(job.id(), "QUEUED", "PARSE", 0, 0);

        // Dispatch async worker only after DB commit so rows are visible to the worker thread.
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                orchestrator.processAsync(
                        job, policy, version, metadata.autoActivate(), metadata.incremental()
                );
            }
        });

        return new PolicyUploadResponse(
                policy.policyCode(),
                policy.id(),
                version.id(),
                version.versionNumber(),
                version.lifecycleStatus(),
                job.id(),
                false,
                "Ingestion job queued."
        );
    }

    @Transactional
    public PolicySummaryResponse activateVersion(String policyCode, int versionNumber) {
        String normalizedCode = policyCode.trim().toUpperCase();
        PolicyRecord policy = policyRepository.findByCode(normalizedCode)
                .orElseThrow(() -> new NoSuchElementException("Policy not found: " + normalizedCode));
        policyRepository.lockByIdForUpdate(policy.id());

        PolicyVersionRecord version = versionRepository.findByPolicyIdAndNumber(policy.id(), versionNumber)
                .orElseThrow(() -> new NoSuchElementException(
                        "Policy version not found: " + normalizedCode + " v" + versionNumber));

        if (version.lifecycleStatus() != PolicyLifecycleStatus.STAGED
                && version.lifecycleStatus() != PolicyLifecycleStatus.SUPERSEDED
                && version.lifecycleStatus() != PolicyLifecycleStatus.ACTIVE) {
            throw new IllegalStateException(
                    "Cannot activate version in lifecycle status: " + version.lifecycleStatus());
        }

        versionRepository.markActiveAndSupersedeOthers(policy.id(), version.id());
        policyRepository.updateActiveVersion(policy.id(), version.id());
        epochService.bumpEpoch();

        return new PolicySummaryResponse(
                policy.id(),
                policy.policyCode(),
                policy.title(),
                policy.department(),
                "ACTIVE",
                version.id(),
                version.versionNumber(),
                version.effectiveFrom(),
                java.time.Instant.now()
        );
    }

    @Transactional
    public void retirePolicy(String policyCode) {
        String normalizedCode = policyCode.trim().toUpperCase();
        int updated = policyRepository.retireByCode(normalizedCode);
        if (updated == 0) {
            throw new NoSuchElementException("Policy not found: " + normalizedCode);
        }
        epochService.bumpEpoch();
    }

    public List<PolicySummaryResponse> listPolicies() {
        return policyRepository.listSummaries();
    }

    public IngestionJobRecord getJob(UUID jobId) {
        return jobRepository.findById(jobId)
                .orElseThrow(() -> new NoSuchElementException("Ingestion job not found: " + jobId));
    }
}
