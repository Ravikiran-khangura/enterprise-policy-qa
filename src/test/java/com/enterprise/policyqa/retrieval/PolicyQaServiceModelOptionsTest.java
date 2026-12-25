package com.enterprise.policyqa.retrieval;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class PolicyQaServiceModelOptionsTest {

    @Test
    void keepsPrefixedDefaultModelUniqueInAvailableModels() {
        PolicyQaService service = new PolicyQaService(
                null, null, null, null, null, null, null,
                "gemini:gemini-3.8-flash",
                "gemini:gemini-3.8-flash,openai:gpt-4o-mini"
        );

        assertThat(service.defaultChatModel()).isEqualTo("gemini:gemini-3.8-flash");
        assertThat(service.availableChatModels())
                .containsExactly("gemini:gemini-3.8-flash", "openai:gpt-4o-mini")
                .doesNotHaveDuplicates();
    }
}