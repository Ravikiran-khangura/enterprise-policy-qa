package com.enterprise.policyqa.config;

import com.google.genai.Client;
import com.google.genai.types.HttpOptions;
import com.google.genai.types.HttpRetryOptions;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.observation.ObservationRegistry;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.model.openai.autoconfigure.OpenAiAutoConfigurationUtil;
import org.springframework.ai.model.openai.autoconfigure.OpenAiChatProperties;
import org.springframework.ai.model.openai.autoconfigure.OpenAiCommonProperties;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.setup.OpenAiSetup;
import org.springframework.ai.openai.http.okhttp.OpenAiHttpClientBuilderCustomizer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.beans.factory.annotation.Value;

@Configuration
@Profile("multi-provider")
@EnableConfigurationProperties({OpenAiCommonProperties.class, OpenAiChatProperties.class})
public class MultiProviderChatConfiguration {

    @Bean
    public Client googleGenAiClient(
            @Value("${spring.ai.google.genai.api-key}") String apiKey,
            @Value("${policyqa.provider.gemini.timeout-ms:30000}") int timeoutMs
    ) {
        HttpRetryOptions retryOptions = HttpRetryOptions.builder()
                .attempts(1)
                .build();
        return Client.builder()
                .apiKey(apiKey)
                .httpOptions(HttpOptions.builder()
                        .timeout(timeoutMs)
                        .retryOptions(retryOptions)
                        .build())
                .build();
    }

    @Bean("openAiAlternateChatClient")
    public ChatClient openAiAlternateChatClient(
            OpenAiCommonProperties commonProperties,
            OpenAiChatProperties chatProperties,
            ObjectProvider<ObservationRegistry> observationRegistry,
            ObjectProvider<MeterRegistry> meterRegistry,
            ObjectProvider<OpenAiHttpClientBuilderCustomizer> httpCustomizers,
            String policyQaSystemPrompt
    ) {
        var connection = OpenAiAutoConfigurationUtil.resolveCommonProperties(commonProperties, chatProperties);
        var observation = observationRegistry.getIfUnique(() -> ObservationRegistry.NOOP);
        var customizers = httpCustomizers.orderedStream().toList();
        var openAiClient = OpenAiSetup.setupSyncClient(
                connection.getBaseUrl(), connection.getApiKey(), connection.getCredential(),
                connection.getMicrosoftDeploymentName(), connection.getMicrosoftFoundryServiceVersion(),
                connection.getOrganizationId(), connection.isMicrosoftFoundry(), connection.isGitHubModels(),
                connection.getModel(), connection.getTimeout(), connection.getMaxRetries(), connection.getProxy(),
                connection.getCustomHeaders(), observation, meterRegistry.getIfAvailable(), customizers
        );
        var openAiClientAsync = OpenAiSetup.setupAsyncClient(
                connection.getBaseUrl(), connection.getApiKey(), connection.getCredential(),
                connection.getMicrosoftDeploymentName(), connection.getMicrosoftFoundryServiceVersion(),
                connection.getOrganizationId(), connection.isMicrosoftFoundry(), connection.isGitHubModels(),
                connection.getModel(), connection.getTimeout(), connection.getMaxRetries(), connection.getProxy(),
                connection.getCustomHeaders(), observation, meterRegistry.getIfAvailable(), customizers
        );
        ChatModel model = OpenAiChatModel.builder()
                .openAiClient(openAiClient)
                .openAiClientAsync(openAiClientAsync)
                .options(chatProperties.toOptions())
                .observationRegistry(observation)
                .meterRegistry(meterRegistry.getIfAvailable())
                .httpClientBuilderCustomizers(customizers)
                .build();
        return ChatClient.builder(model).defaultSystem(policyQaSystemPrompt).build();
    }
}