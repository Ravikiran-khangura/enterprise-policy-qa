package com.enterprise.policyqa.ingestion;

import com.enterprise.policyqa.config.PolicyQaProperties;
import com.enterprise.policyqa.domain.PolicyChunkDraft;
import com.enterprise.policyqa.observability.PolicyQaMetrics;
import com.enterprise.policyqa.repository.PolicyChunkRepository;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.IntConsumer;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingOptions;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;
import org.springframework.stereotype.Component;

@Component
public class EmbeddingBatcher {

    private static final Logger log = LoggerFactory.getLogger(EmbeddingBatcher.class);

    private final EmbeddingModel embeddingModel;
    private final EmbeddingOptionsFactory optionsFactory;
    private final PolicyChunkRepository chunkRepository;
    private final PolicyQaProperties.Embedding config;
    private final PolicyQaMetrics metrics;

    public EmbeddingBatcher(
            EmbeddingModel embeddingModel,
            EmbeddingOptionsFactory optionsFactory,
            PolicyChunkRepository chunkRepository,
            PolicyQaProperties properties,
            PolicyQaMetrics metrics
    ) {
        this.embeddingModel = embeddingModel;
        this.optionsFactory = optionsFactory;
        this.chunkRepository = chunkRepository;
        this.config = properties.embedding();
        this.metrics = metrics;
    }

    public List<float[]> embedWithIncrementalReuse(
            UUID policyId,
            List<PolicyChunkDraft> chunks,
            boolean incremental,
            IntConsumer progressCallback
    ) {
        Map<String, float[]> reusable = Map.of();
        if (incremental) {
            Set<String> hashes = chunks.stream()
                    .map(chunk -> chunk.chunkSha256())
                    .collect(Collectors.toSet());
            reusable = chunkRepository.findReusableEmbeddings(policyId, config.modelName(), hashes);
            if (!reusable.isEmpty()) {
                log.info("Incremental re-index reusing {} existing chunk embeddings for policy {}",
                        reusable.size(), policyId);
            }
        }

        Map<Integer, float[]> resolvedByIndex = new HashMap<>();
        List<PolicyChunkDraft> toEmbed = new ArrayList<>();
        int reusedCount = 0;

        for (PolicyChunkDraft chunk : chunks) {
            float[] existing = reusable.get(chunk.chunkSha256());
            if (existing != null && existing.length == config.dimensions()) {
                resolvedByIndex.put(chunk.chunkIndex(), existing);
                reusedCount++;
            } else {
                toEmbed.add(chunk);
            }
        }
        metrics.recordEmbeddedChunks(reusedCount, true);
        progressCallback.accept(reusedCount);

        EmbeddingOptions docOptions = optionsFactory.forDocumentBatch();
        int batchSize = Math.max(1, config.batchSize());
        int embeddedCount = reusedCount;

        for (int start = 0; start < toEmbed.size(); start += batchSize) {
            List<PolicyChunkDraft> batch = toEmbed.subList(start, Math.min(start + batchSize, toEmbed.size()));
            List<String> texts = batch.stream().map(chunk -> chunk.content()).toList();
            List<float[]> vectors = embedBatchWithBackoff(texts, docOptions);
            for (int i = 0; i < batch.size(); i++) {
                resolvedByIndex.put(batch.get(i).chunkIndex(), vectors.get(i));
            }
            embeddedCount += batch.size();
            metrics.recordEmbeddedChunks(batch.size(), false);
            progressCallback.accept(embeddedCount);
        }

        List<float[]> ordered = new ArrayList<>(chunks.size());
        for (PolicyChunkDraft chunk : chunks) {
            ordered.add(resolvedByIndex.get(chunk.chunkIndex()));
        }
        return ordered;
    }

    private List<float[]> embedBatchWithBackoff(List<String> texts, EmbeddingOptions options) {
        long backoffMs = config.initialBackoffMs();
        int maxRetries = Math.max(0, config.maxRetries());

        for (int attempt = 0; ; attempt++) {
            try {
                EmbeddingRequest request = new EmbeddingRequest(texts, options);
                EmbeddingResponse response = embeddingModel.call(request);
                return response.getResults().stream()
                        .map(result -> result.getOutput())
                        .toList();
            } catch (RuntimeException ex) {
                if (attempt >= maxRetries) {
                    throw ex;
                }
                long jitterMs = (long) (Math.random() * 250L);
                long sleepMs = backoffMs + jitterMs;
                log.warn("Embedding batch failed (attempt {}/{}), retrying in {}ms: {}",
                        attempt + 1, maxRetries, sleepMs, ex.getMessage());
                sleepQuietly(sleepMs);
                backoffMs *= 2;
            }
        }
    }

    private void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while backing off embedding call", ie);
        }
    }
}
