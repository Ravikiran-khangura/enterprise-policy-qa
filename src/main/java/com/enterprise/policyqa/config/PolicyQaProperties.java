package com.enterprise.policyqa.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "policyqa")
public record PolicyQaProperties(
        Storage storage,
        Embedding embedding,
        Chunking chunking,
        Retrieval retrieval,
        Cache cache,
        RateLimit rateLimit
) {
    public record Storage(String localRoot) {}

    public record Embedding(
            String modelName,
            int dimensions,
            int batchSize,
            int maxRetries,
            long initialBackoffMs
    ) {}

    public record Chunking(
            int targetTokens,
            int maxTokens,
            int overlapTokens
    ) {}

    public record Retrieval(
            int topK,
            int candidateLimit,
            double minCosineThreshold,
            int rrfK,
            int hnswEfSearch,
            int hnswMaxScanTuples,
            String iterativeScan
    ) {}

    public record Cache(
            Duration responseTtl,
            Duration embeddingTtl,
            Duration lockTtl,
            Duration jobStatusTtl
    ) {}

    public record RateLimit(int requestsPerMinute) {}
}
