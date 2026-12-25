package com.enterprise.policyqa.ingestion;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class HashingUtilsTest {

    @Test
    void normalizesWhitespaceCasingAndTrailingPunctuation() {
        assertThat(HashingUtils.normalizeQuery("  What is   the PTO carryover limit?!  "))
                .isEqualTo("what is the pto carryover limit");
    }

    @Test
    void producesDeterministic64CharSha256Hex() {
        String first = HashingUtils.sha256Hex("policy-body");
        String second = HashingUtils.sha256Hex("policy-body");
        assertThat(first).hasSize(64).isEqualTo(second);
    }
}
