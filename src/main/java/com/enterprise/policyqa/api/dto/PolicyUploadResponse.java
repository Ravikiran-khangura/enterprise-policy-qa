package com.enterprise.policyqa.api.dto;

import com.enterprise.policyqa.domain.PolicyLifecycleStatus;
import java.util.UUID;

public record PolicyUploadResponse(
        String policyCode,
        UUID policyId,
        UUID policyVersionId,
        int versionNumber,
        PolicyLifecycleStatus lifecycleStatus,
        UUID jobId,
        boolean deduplicated,
        String message
) {}
