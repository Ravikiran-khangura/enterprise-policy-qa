package com.enterprise.policyqa.cache;

import com.enterprise.policyqa.api.dto.QaAnswerResponse;
import com.enterprise.policyqa.config.PolicyQaProperties;
import com.enterprise.policyqa.ingestion.HashingUtils;
import com.enterprise.policyqa.observability.PolicyQaMetrics;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

@Service
public class PolicyCacheService {

    private static final Logger log = LoggerFactory.getLogger(PolicyCacheService.class);
    private static final DefaultRedisScript<Long> UNLOCK_SCRIPT = new DefaultRedisScript<>(
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end",
            Long.class
    );

    private final StringRedisTemplate redis;
    private final JsonMapper jsonMapper;
    private final PolicyQaProperties.Cache cacheConfig;
    private final PolicyQaMetrics metrics;

    public PolicyCacheService(
            StringRedisTemplate redis,
            JsonMapper jsonMapper,
            PolicyQaProperties properties,
            PolicyQaMetrics metrics
    ) {
        this.redis = redis;
        this.jsonMapper = jsonMapper;
        this.cacheConfig = properties.cache();
        this.metrics = metrics;
    }

    public String responseKey(long epoch, String normalizedQuery, String department, LocalDate asOfDate, String model) {
        String dept = (department == null || department.isBlank()) ? "all" : department.trim().toLowerCase();
        String date = asOfDate == null ? LocalDate.now().toString() : asOfDate.toString();
        String selectedModel = (model == null || model.isBlank()) ? "default" : model.trim().toLowerCase();
        String hash = HashingUtils.sha256Hex(normalizedQuery + "|" + dept + "|" + date + "|" + selectedModel);
        return "qa:v1:" + epoch + ":" + hash;
    }

    public Optional<QaAnswerResponse> getCachedAnswer(String key) {
        try {
            String raw = redis.opsForValue().get(key);
            if (raw == null) {
                return Optional.empty();
            }
            return Optional.of(jsonMapper.readValue(raw, QaAnswerResponse.class));
        } catch (RuntimeException ex) {
            metrics.recordRedisError("cache_get_answer");
            log.warn("Fail-open reading answer cache key {}: {}", key, ex.getMessage());
            return Optional.empty();
        }
    }

    public void putCachedAnswer(String key, QaAnswerResponse response) {
        try {
            String json = jsonMapper.writeValueAsString(response);
            redis.opsForValue().set(key, json, cacheConfig.responseTtl());
        } catch (RuntimeException ex) {
            metrics.recordRedisError("cache_put_answer");
            log.warn("Fail-open writing answer cache key {}: {}", key, ex.getMessage());
        }
    }

    public Optional<float[]> getCachedEmbedding(String modelName, int dims, String normalizedQuery) {
        String key = embeddingKey(modelName, dims, normalizedQuery);
        try {
            String raw = redis.opsForValue().get(key);
            if (raw == null) {
                return Optional.empty();
            }
            return Optional.of(jsonMapper.readValue(raw, float[].class));
        } catch (RuntimeException ex) {
            metrics.recordRedisError("cache_get_embed");
            return Optional.empty();
        }
    }

    public void putCachedEmbedding(String modelName, int dims, String normalizedQuery, float[] vector) {
        String key = embeddingKey(modelName, dims, normalizedQuery);
        try {
            redis.opsForValue().set(key, jsonMapper.writeValueAsString(vector), cacheConfig.embeddingTtl());
        } catch (RuntimeException ex) {
            metrics.recordRedisError("cache_put_embed");
        }
    }

    public Optional<String> tryAcquireIngestionLock(UUID policyId) {
        String key = "lock:ingest:" + policyId;
        String token = UUID.randomUUID().toString();
        try {
            Boolean acquired = redis.opsForValue().setIfAbsent(key, token, cacheConfig.lockTtl());
            return Boolean.TRUE.equals(acquired) ? Optional.of(token) : Optional.empty();
        } catch (RuntimeException ex) {
            metrics.recordRedisError("lock_acquire");
            throw new IllegalStateException("Redis unavailable to acquire ingestion lock", ex);
        }
    }

    public void releaseIngestionLock(UUID policyId, String token) {
        if (token == null) {
            return;
        }
        String key = "lock:ingest:" + policyId;
        try {
            redis.execute(UNLOCK_SCRIPT, List.of(key), token);
        } catch (RuntimeException ex) {
            metrics.recordRedisError("lock_release");
            log.warn("Failed releasing ingestion lock {}: {}", key, ex.getMessage());
        }
    }

    public void publishJobStatus(UUID jobId, String status, String stage, int embedded, int total) {
        String key = "job:ingest:" + jobId;
        try {
            redis.opsForHash().putAll(key, Map.of(
                    "status", status,
                    "stage", stage,
                    "embedded", Integer.toString(embedded),
                    "total", Integer.toString(total)
            ));
            redis.expire(key, cacheConfig.jobStatusTtl());
        } catch (RuntimeException ex) {
            metrics.recordRedisError("job_status");
        }
    }

    private String embeddingKey(String modelName, int dims, String normalizedQuery) {
        return "emb:v1:" + modelName + ":" + dims + ":" + HashingUtils.sha256Hex(normalizedQuery);
    }
}
