package com.enterprise.policyqa.repository;

import com.enterprise.policyqa.domain.IngestionJobRecord;
import com.enterprise.policyqa.domain.IngestionJobStatus;
import com.enterprise.policyqa.domain.IngestionStage;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class IngestionJobRepository {

    private final JdbcClient jdbc;

    public IngestionJobRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public IngestionJobRecord create(UUID policyVersionId, String idempotencyKey) {
        return jdbc.sql("""
                INSERT INTO ingestion_jobs (policy_version_id, status, stage, idempotency_key)
                VALUES (:versionId, 'QUEUED', 'PARSE', :idempotencyKey)
                RETURNING *
                """)
                .param("versionId", policyVersionId)
                .param("idempotencyKey", idempotencyKey)
                .query(this::mapJob)
                .single();
    }

    public Optional<IngestionJobRecord> findById(UUID jobId) {
        return jdbc.sql("SELECT * FROM ingestion_jobs WHERE id = :id")
                .param("id", jobId)
                .query(this::mapJob)
                .optional();
    }

    public Optional<IngestionJobRecord> findByIdempotencyKey(String idempotencyKey) {
        return jdbc.sql("SELECT * FROM ingestion_jobs WHERE idempotency_key = :key")
                .param("key", idempotencyKey)
                .query(this::mapJob)
                .optional();
    }

    public void markRunning(UUID jobId, IngestionStage stage) {
        jdbc.sql("""
                UPDATE ingestion_jobs
                SET status = 'RUNNING',
                    stage = :stage,
                    attempt_count = attempt_count + 1,
                    started_at = COALESCE(started_at, now()),
                    error_message = NULL
                WHERE id = :id
                """)
                .param("id", jobId)
                .param("stage", stage.name())
                .update();
    }

    public void updateProgress(UUID jobId, IngestionStage stage, int totalChunks, int embeddedChunks) {
        jdbc.sql("""
                UPDATE ingestion_jobs
                SET stage = :stage,
                    total_chunks = :totalChunks,
                    embedded_chunks = :embeddedChunks
                WHERE id = :id
                """)
                .param("id", jobId)
                .param("stage", stage.name())
                .param("totalChunks", totalChunks)
                .param("embeddedChunks", embeddedChunks)
                .update();
    }

    public void markSucceeded(UUID jobId, int totalChunks) {
        jdbc.sql("""
                UPDATE ingestion_jobs
                SET status = 'SUCCEEDED',
                    stage = 'ACTIVATE',
                    total_chunks = :totalChunks,
                    embedded_chunks = :totalChunks,
                    finished_at = now()
                WHERE id = :id
                """)
                .param("id", jobId)
                .param("totalChunks", totalChunks)
                .update();
    }

    public void markFailed(UUID jobId, String errorMessage) {
        jdbc.sql("""
                UPDATE ingestion_jobs
                SET status = 'FAILED',
                    error_message = :errorMessage,
                    finished_at = now()
                WHERE id = :id
                """)
                .param("id", jobId)
                .param("errorMessage", errorMessage)
                .update();
    }

    private IngestionJobRecord mapJob(ResultSet rs, int rowNum) throws SQLException {
        Timestamp started = rs.getTimestamp("started_at");
        Timestamp finished = rs.getTimestamp("finished_at");
        return new IngestionJobRecord(
                rs.getObject("id", UUID.class),
                rs.getObject("policy_version_id", UUID.class),
                IngestionJobStatus.valueOf(rs.getString("status")),
                IngestionStage.valueOf(rs.getString("stage")),
                rs.getInt("attempt_count"),
                rs.getInt("total_chunks"),
                rs.getInt("embedded_chunks"),
                rs.getString("error_message"),
                rs.getString("idempotency_key"),
                started != null ? started.toInstant() : null,
                finished != null ? finished.toInstant() : null,
                rs.getTimestamp("created_at").toInstant()
        );
    }
}
