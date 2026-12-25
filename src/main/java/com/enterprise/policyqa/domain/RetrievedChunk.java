package com.enterprise.policyqa.domain;

import java.time.LocalDate;
import java.util.UUID;

public record RetrievedChunk(
        UUID chunkId,
        String policyCode,
        String policyTitle,
        int versionNumber,
        LocalDate effectiveFrom,
        String sectionPath,
        Integer pageStart,
        Integer pageEnd,
        String content,
        double rrfScore,
        Double cosineSimilarity,
        Double ftsRank
) {}
