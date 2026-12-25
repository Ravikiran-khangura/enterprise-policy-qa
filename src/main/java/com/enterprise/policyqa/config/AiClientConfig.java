package com.enterprise.policyqa.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;

@Configuration
public class AiClientConfig {

    @Bean
    public String policyQaSystemPrompt(
            @Value("classpath:prompts/policy-qa-system.st") Resource systemPromptResource
    ) throws IOException {
        return systemPromptResource.getContentAsString(StandardCharsets.UTF_8);
    }

    @Bean
    public ChatClient policyQaChatClient(ChatModel chatModel, String policyQaSystemPrompt) {
        // Sampling parameters (temperature, top_p, top_k) are intentionally omitted
        // to stay compliant with Gemini 3.6+ / 3.8 model requirements.
        return ChatClient.builder(chatModel)
                .defaultSystem(policyQaSystemPrompt)
                .build();
    }
}
