package com.enterprise.policyqa.domain;

import java.time.Instant;
import java.util.UUID;

public record PolicyRecord(
        UUID id,
        String policyCode,
        String title,
        String department,
        String tenantId,
        String accessScope,
        UUID activeVersionId,
        String status,
        Instant createdAt,
        Instant updatedAt
) {}
