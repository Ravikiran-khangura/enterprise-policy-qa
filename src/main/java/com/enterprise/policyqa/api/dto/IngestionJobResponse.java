package com.enterprise.policyqa.api.dto;

import com.enterprise.policyqa.domain.IngestionJobStatus;
import com.enterprise.policyqa.domain.IngestionStage;
import java.time.Instant;
import java.util.UUID;

public record IngestionJobResponse(
        UUID jobId,
        UUID policyVersionId,
        IngestionJobStatus status,
        IngestionStage stage,
        int attemptCount,
        int totalChunks,
        int embeddedChunks,
        String errorMessage,
        Instant startedAt,
        Instant finishedAt,
        Instant createdAt
) {}
