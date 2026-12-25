package com.enterprise.policyqa.api.dto;

import java.util.List;

public record QaAnswerResponse(
        String requestId,
        AnswerStatus status,
        String answer,
        List<PolicyCitation> citations,
        Meta meta
) {
    public record Meta(
            boolean cacheHit,
            long corpusEpoch,
            String model,
            long latencyMs
    ) {}
}
