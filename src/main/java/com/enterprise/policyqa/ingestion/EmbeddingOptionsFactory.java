package com.enterprise.policyqa.ingestion;

import com.enterprise.policyqa.config.PolicyQaProperties;
import org.springframework.ai.embedding.EmbeddingOptions;
import org.springframework.ai.google.genai.text.GoogleGenAiTextEmbeddingOptions;
import org.springframework.ai.google.genai.text.GoogleGenAiTextEmbeddingOptions.TaskType;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Supplies asymmetric task types (RETRIEVAL_DOCUMENT vs RETRIEVAL_QUERY) for Gemini embeddings,
 * falling back to provider-neutral defaults when running the OpenAI-compatible profile.
 */
@Component
public class EmbeddingOptionsFactory {

    private final PolicyQaProperties.Embedding config;
    private final boolean googleGenAiActive;

    public EmbeddingOptionsFactory(
            PolicyQaProperties properties,
            @Value("${spring.ai.model.embedding.text:google-genai}")
            String embeddingProvider
    ) {
        this.config = properties.embedding();
        this.googleGenAiActive = "google-genai".equalsIgnoreCase(embeddingProvider);
    }

    public EmbeddingOptions forDocumentBatch() {
        if (googleGenAiActive) {
            return GoogleGenAiTextEmbeddingOptions.builder()
                    .model(config.modelName())
                    .dimensions(config.dimensions())
                    .taskType(TaskType.RETRIEVAL_DOCUMENT)
                    .build();
        }
        return null;
    }

    public EmbeddingOptions forQuery() {
        if (googleGenAiActive) {
            return GoogleGenAiTextEmbeddingOptions.builder()
                    .model(config.modelName())
                    .dimensions(config.dimensions())
                    .taskType(TaskType.RETRIEVAL_QUERY)
                    .build();
        }
        return null;
    }
}
