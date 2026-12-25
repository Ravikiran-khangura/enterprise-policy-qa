package com.enterprise.policyqa.observability;

import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import org.springframework.stereotype.Component;

@Component
public class PolicyQaMetrics {

    private final MeterRegistry registry;

    public PolicyQaMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    public void recordQaRequest(String status, boolean cacheHit, String department) {
        String dept = (department == null || department.isBlank()) ? "all" : department;
        registry.counter(
                "qa.requests.total",
                "status", status,
                "cache_hit", String.valueOf(cacheHit),
                "department", dept
        ).increment();
    }

    public void recordQaStageLatency(String stage, long durationMs) {
        registry.timer("qa.latency.ms", "stage", stage)
                .record(Duration.ofMillis(Math.max(0L, durationMs)));
    }

    public void recordStrippedCitations(int count) {
        if (count > 0) {
            registry.counter("qa.citations.hallucinated_stripped.total").increment(count);
        }
    }

    public void recordIngestionJob(String status, String stage) {
        registry.counter("ingestion.jobs.total", "status", status, "stage", stage).increment();
    }

    public void recordEmbeddedChunks(int count, boolean reused) {
        if (count > 0) {
            registry.counter("ingestion.chunks.embedded.total", "reused", String.valueOf(reused))
                    .increment(count);
        }
    }

    public void recordRedisError(String operation) {
        registry.counter("redis.errors.total", "op", operation).increment();
    }
}
