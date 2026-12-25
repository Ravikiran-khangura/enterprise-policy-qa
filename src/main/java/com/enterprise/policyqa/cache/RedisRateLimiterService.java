package com.enterprise.policyqa.cache;

import com.enterprise.policyqa.config.PolicyQaProperties;
import com.enterprise.policyqa.observability.PolicyQaMetrics;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

/**
 * Fixed-window per-caller rate limiter backed by Redis INCR + EXPIRE,
 * with a bounded in-memory fallback if Redis is temporarily unavailable.
 */
@Service
public class RedisRateLimiterService {

    private static final Logger log = LoggerFactory.getLogger(RedisRateLimiterService.class);

    private final StringRedisTemplate redis;
    private final int requestsPerMinute;
    private final PolicyQaMetrics metrics;
    private final ConcurrentHashMap<String, WindowCounter> localFallback = new ConcurrentHashMap<>();

    public RedisRateLimiterService(
            StringRedisTemplate redis,
            PolicyQaProperties properties,
            PolicyQaMetrics metrics
    ) {
        this.redis = redis;
        this.requestsPerMinute = Math.max(1, properties.rateLimit().requestsPerMinute());
        this.metrics = metrics;
    }

    public boolean allow(String callerId) {
        long minuteBucket = Instant.now().getEpochSecond() / 60L;
        String safeCaller = (callerId == null || callerId.isBlank()) ? "anonymous" : callerId;
        String key = "rl:qa:" + safeCaller + ":" + minuteBucket;

        try {
            Long count = redis.opsForValue().increment(key);
            if (count != null && count == 1L) {
                redis.expire(key, Duration.ofMinutes(2));
            }
            return count == null || count <= requestsPerMinute;
        } catch (RuntimeException ex) {
            metrics.recordRedisError("rate_limit");
            log.warn("Redis unavailable for rate limiter, using local fallback: {}", ex.getMessage());
            return allowLocalFallback(safeCaller, minuteBucket);
        }
    }

    private boolean allowLocalFallback(String caller, long minuteBucket) {
        WindowCounter counter = localFallback.compute(caller, (k, existing) -> {
            if (existing == null || existing.bucket != minuteBucket) {
                return new WindowCounter(minuteBucket, new AtomicInteger(0));
            }
            return existing;
        });
        return counter.count.incrementAndGet() <= requestsPerMinute;
    }

    private record WindowCounter(long bucket, AtomicInteger count) {}
}
