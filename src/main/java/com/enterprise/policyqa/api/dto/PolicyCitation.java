package com.enterprise.policyqa.api.dto;

import java.time.LocalDate;
import java.util.UUID;

public record PolicyCitation(
        UUID chunkId,
        String policyCode,
        String policyTitle,
        int versionNumber,
        LocalDate effectiveFrom,
        String sectionPath,
        Integer pageStart,
        Integer pageEnd,
        double score,
        String excerpt
) {}
