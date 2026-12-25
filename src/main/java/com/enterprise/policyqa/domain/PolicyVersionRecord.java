package com.enterprise.policyqa.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public record PolicyVersionRecord(
        UUID id,
        UUID policyId,
        int versionNumber,
        PolicyLifecycleStatus lifecycleStatus,
        String sourceFilename,
        String mimeType,
        String storageUri,
        String fileSha256,
        LocalDate effectiveFrom,
        LocalDate effectiveTo,
        String embeddingModel,
        int embeddingDims,
        int chunkCount,
        String uploadedBy,
        Instant activatedAt,
        Instant createdAt
) {}
