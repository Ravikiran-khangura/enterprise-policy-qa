package com.enterprise.policyqa.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;

public record PolicyUploadMetadata(
        @NotBlank @Size(max = 256) String title,
        @NotBlank @Size(max = 64) String department,
        LocalDate effectiveFrom,
        LocalDate effectiveTo,
        boolean autoActivate,
        boolean incremental,
        @Size(max = 128) String uploadedBy,
        @Size(max = 128) String idempotencyKey
) {
    public LocalDate effectiveFromOrToday() {
        return effectiveFrom != null ? effectiveFrom : LocalDate.now();
    }

    public String uploadedByOrSystem() {
        return (uploadedBy != null && !uploadedBy.isBlank()) ? uploadedBy.trim() : "system";
    }
}
