package com.enterprise.policyqa.domain;

import java.time.Instant;
import java.util.UUID;

public record IngestionJobRecord(
        UUID id,
        UUID policyVersionId,
        IngestionJobStatus status,
        IngestionStage stage,
        int attemptCount,
        int totalChunks,
        int embeddedChunks,
        String errorMessage,
        String idempotencyKey,
        Instant startedAt,
        Instant finishedAt,
        Instant createdAt
) {}
