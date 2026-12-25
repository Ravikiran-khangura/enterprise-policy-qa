package com.enterprise.policyqa.retrieval;

import com.enterprise.policyqa.cache.PolicyCacheService;
import com.enterprise.policyqa.config.PolicyQaProperties;
import com.enterprise.policyqa.ingestion.EmbeddingOptionsFactory;
import com.enterprise.policyqa.ingestion.HashingUtils;
import java.util.List;
import java.util.Optional;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;
import org.springframework.stereotype.Service;

@Service
public class PolicyEmbeddingService {

    private final EmbeddingModel embeddingModel;
    private final EmbeddingOptionsFactory optionsFactory;
    private final PolicyCacheService cacheService;
    private final PolicyQaProperties.Embedding config;

    public PolicyEmbeddingService(
            EmbeddingModel embeddingModel,
            EmbeddingOptionsFactory optionsFactory,
            PolicyCacheService cacheService,
            PolicyQaProperties properties
    ) {
        this.embeddingModel = embeddingModel;
        this.optionsFactory = optionsFactory;
        this.cacheService = cacheService;
        this.config = properties.embedding();
    }

    public float[] embedQuery(String rawQuery) {
        String normalized = HashingUtils.normalizeQuery(rawQuery);
        Optional<float[]> cached = cacheService.getCachedEmbedding(
                config.modelName(), config.dimensions(), normalized
        );
        if (cached.isPresent()) {
            return cached.get();
        }
        EmbeddingRequest request = new EmbeddingRequest(List.of(rawQuery), optionsFactory.forQuery());
        EmbeddingResponse response = embeddingModel.call(request);
        float[] vector = response.getResults().getFirst().getOutput();
        cacheService.putCachedEmbedding(config.modelName(), config.dimensions(), normalized, vector);
        return vector;
    }
}
