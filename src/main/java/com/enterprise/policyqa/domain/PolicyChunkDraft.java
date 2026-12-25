package com.enterprise.policyqa.domain;

import java.util.Map;

public record PolicyChunkDraft(
        int chunkIndex,
        String sectionPath,
        Integer pageStart,
        Integer pageEnd,
        String content,
        int tokenCount,
        String chunkSha256,
        Map<String, Object> metadata
) {}
