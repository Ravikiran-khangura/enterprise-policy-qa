package com.enterprise.policyqa.repository;

import com.enterprise.policyqa.domain.PolicyLifecycleStatus;
import com.enterprise.policyqa.domain.PolicyVersionRecord;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class PolicyVersionRepository {

    private final JdbcClient jdbc;

    public PolicyVersionRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<PolicyVersionRecord> findExistingByHash(UUID policyId, String fileSha256) {
        return jdbc.sql("""
                SELECT * FROM policy_versions
                WHERE policy_id = :policyId
                  AND file_sha256 = :sha
                  AND lifecycle_status IN ('STAGED', 'ACTIVE')
                ORDER BY version_number DESC
                LIMIT 1
                """)
                .param("policyId", policyId)
                .param("sha", fileSha256)
                .query(this::mapVersion)
                .optional();
    }

    public int nextVersionNumber(UUID policyId) {
        Integer next = jdbc.sql("""
                SELECT COALESCE(MAX(version_number), 0) + 1
                FROM policy_versions
                WHERE policy_id = :policyId
                """)
                .param("policyId", policyId)
                .query(Integer.class)
                .single();
        return next != null ? next : 1;
    }

    public PolicyVersionRecord insert(
            UUID policyId,
            int versionNumber,
            PolicyLifecycleStatus status,
            String sourceFilename,
            String mimeType,
            String storageUri,
            String fileSha256,
            LocalDate effectiveFrom,
            LocalDate effectiveTo,
            String embeddingModel,
            int embeddingDims,
            String uploadedBy
    ) {
        return jdbc.sql("""
                INSERT INTO policy_versions (
                    policy_id, version_number, lifecycle_status, source_filename, mime_type,
                    storage_uri, file_sha256, effective_from, effective_to,
                    embedding_model, embedding_dims, uploaded_by
                )
                VALUES (
                    :policyId, :versionNumber, :status, :sourceFilename, :mimeType,
                    :storageUri, :fileSha256, :effectiveFrom, :effectiveTo,
                    :embeddingModel, :embeddingDims, :uploadedBy
                )
                RETURNING *
                """)
                .param("policyId", policyId)
                .param("versionNumber", versionNumber)
                .param("status", status.name())
                .param("sourceFilename", sourceFilename)
                .param("mimeType", mimeType)
                .param("storageUri", storageUri)
                .param("fileSha256", fileSha256)
                .param("effectiveFrom", effectiveFrom)
                .param("effectiveTo", effectiveTo)
                .param("embeddingModel", embeddingModel)
                .param("embeddingDims", embeddingDims)
                .param("uploadedBy", uploadedBy)
                .query(this::mapVersion)
                .single();
    }

    public Optional<PolicyVersionRecord> findById(UUID versionId) {
        return jdbc.sql("SELECT * FROM policy_versions WHERE id = :id")
                .param("id", versionId)
                .query(this::mapVersion)
                .optional();
    }

    public Optional<PolicyVersionRecord> findByPolicyIdAndNumber(UUID policyId, int versionNumber) {
        return jdbc.sql("""
                SELECT * FROM policy_versions
                WHERE policy_id = :policyId AND version_number = :versionNumber
                """)
                .param("policyId", policyId)
                .param("versionNumber", versionNumber)
                .query(this::mapVersion)
                .optional();
    }

    public void updateStatus(UUID versionId, PolicyLifecycleStatus status) {
        jdbc.sql("""
                UPDATE policy_versions
                SET lifecycle_status = :status
                WHERE id = :id
                """)
                .param("id", versionId)
                .param("status", status.name())
                .update();
    }

    public void markStaged(UUID versionId, int chunkCount) {
        jdbc.sql("""
                UPDATE policy_versions
                SET lifecycle_status = 'STAGED',
                    chunk_count = :chunkCount
                WHERE id = :id
                """)
                .param("id", versionId)
                .param("chunkCount", chunkCount)
                .update();
    }

    public void markActiveAndSupersedeOthers(UUID policyId, UUID newActiveVersionId) {
        jdbc.sql("""
                UPDATE policy_versions
                SET lifecycle_status = 'SUPERSEDED'
                WHERE policy_id = :policyId
                  AND id <> :newActiveVersionId
                  AND lifecycle_status = 'ACTIVE'
                """)
                .param("policyId", policyId)
                .param("newActiveVersionId", newActiveVersionId)
                .update();

        jdbc.sql("""
                UPDATE policy_versions
                SET lifecycle_status = 'ACTIVE',
                    activated_at = now()
                WHERE id = :newActiveVersionId
                """)
                .param("newActiveVersionId", newActiveVersionId)
                .update();
    }

    private PolicyVersionRecord mapVersion(ResultSet rs, int rowNum) throws SQLException {
        java.sql.Date effFrom = rs.getDate("effective_from");
        java.sql.Date effTo = rs.getDate("effective_to");
        Timestamp activatedAt = rs.getTimestamp("activated_at");
        return new PolicyVersionRecord(
                rs.getObject("id", UUID.class),
                rs.getObject("policy_id", UUID.class),
                rs.getInt("version_number"),
                PolicyLifecycleStatus.valueOf(rs.getString("lifecycle_status")),
                rs.getString("source_filename"),
                rs.getString("mime_type"),
                rs.getString("storage_uri"),
                rs.getString("file_sha256").trim(),
                effFrom != null ? effFrom.toLocalDate() : null,
                effTo != null ? effTo.toLocalDate() : null,
                rs.getString("embedding_model"),
                rs.getInt("embedding_dims"),
                rs.getInt("chunk_count"),
                rs.getString("uploaded_by"),
                activatedAt != null ? activatedAt.toInstant() : null,
                rs.getTimestamp("created_at").toInstant()
        );
    }
}
