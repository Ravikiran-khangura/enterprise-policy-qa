package com.enterprise.policyqa.api.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public record PolicySummaryResponse(
        UUID id,
        String policyCode,
        String title,
        String department,
        String status,
        UUID activeVersionId,
        Integer activeVersionNumber,
        LocalDate effectiveFrom,
        Instant updatedAt
) {}
