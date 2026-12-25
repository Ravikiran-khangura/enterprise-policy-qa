package com.enterprise.policyqa.cache;

import com.enterprise.policyqa.observability.PolicyQaMetrics;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Maintains a monotonically increasing corpus epoch backed by PostgreSQL (source of truth)
 * and mirrored in Redis for O(1) atomic cache invalidation on policy activation/rollback/retire.
 */
@Service
public class CorpusEpochService {

    private static final Logger log = LoggerFactory.getLogger(CorpusEpochService.class);
    private static final String REDIS_EPOCH_KEY = "qa:epoch:global";
    private static final String DB_EPOCH_KEY = "corpus_epoch";

    private final JdbcClient jdbc;
    private final StringRedisTemplate redis;
    private final PolicyQaMetrics metrics;

    public CorpusEpochService(JdbcClient jdbc, StringRedisTemplate redis, PolicyQaMetrics metrics) {
        this.jdbc = jdbc;
        this.redis = redis;
        this.metrics = metrics;
    }

    public long currentEpoch() {
        try {
            String cached = redis.opsForValue().get(REDIS_EPOCH_KEY);
            if (cached != null) {
                return Long.parseLong(cached);
            }
        } catch (RuntimeException ex) {
            metrics.recordRedisError("epoch_get");
            log.warn("Redis unavailable reading corpus epoch, falling back to PostgreSQL: {}", ex.getMessage());
        }

        long dbEpoch = readEpochFromDb();
        try {
            redis.opsForValue().set(REDIS_EPOCH_KEY, Long.toString(dbEpoch));
        } catch (RuntimeException ex) {
            metrics.recordRedisError("epoch_seed");
        }
        return dbEpoch;
    }

    public long bumpEpoch() {
        Long nextEpoch = jdbc.sql("""
                UPDATE system_state
                SET bigint_val = bigint_val + 1,
                    updated_at = now()
                WHERE state_key = :key
                RETURNING bigint_val
                """)
                .param("key", DB_EPOCH_KEY)
                .query(Long.class)
                .single();
        long epoch = nextEpoch != null ? nextEpoch : 1L;
        try {
            redis.opsForValue().set(REDIS_EPOCH_KEY, Long.toString(epoch));
        } catch (RuntimeException ex) {
            metrics.recordRedisError("epoch_bump");
            log.warn("Failed mirroring corpus epoch {} to Redis: {}", epoch, ex.getMessage());
        }
        return epoch;
    }

    private long readEpochFromDb() {
        return jdbc.sql("SELECT bigint_val FROM system_state WHERE state_key = :key")
                .param("key", DB_EPOCH_KEY)
                .query(Long.class)
                .optional()
                .orElse(1L);
    }
}
