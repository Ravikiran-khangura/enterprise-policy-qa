package com.enterprise.policyqa.ingestion;

public final class TokenEstimator {

    private TokenEstimator() {}

    /**
     * Conservative English token estimate (~4 chars/token) used to keep chunks
     * safely below embedding model token ceilings without an external tokenizer call.
     */
    public static int estimateTokens(String text) {
        if (text == null || text.isBlank()) {
            return 0;
        }
        int charEstimate = (int) Math.ceil(text.length() / 4.0);
        int wordEstimate = (int) Math.ceil(text.trim().split("\\s+").length * 1.3);
        return Math.max(charEstimate, wordEstimate);
    }
}
