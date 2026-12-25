package com.enterprise.policyqa.repository;

import com.enterprise.policyqa.api.dto.PolicySummaryResponse;
import com.enterprise.policyqa.domain.PolicyRecord;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class PolicyRepository {

    private final JdbcClient jdbc;

    public PolicyRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public PolicyRecord upsertPolicy(String policyCode, String title, String department) {
        return jdbc.sql("""
                INSERT INTO policies (policy_code, title, department, status, updated_at)
                VALUES (:code, :title, :department, 'ACTIVE', now())
                ON CONFLICT (policy_code) DO UPDATE
                    SET title = EXCLUDED.title,
                        department = EXCLUDED.department,
                        status = 'ACTIVE',
                        updated_at = now()
                RETURNING id, policy_code, title, department, tenant_id, access_scope,
                          active_version_id, status, created_at, updated_at
                """)
                .param("code", policyCode)
                .param("title", title)
                .param("department", department)
                .query(this::mapPolicy)
                .single();
    }

    public Optional<PolicyRecord> findByCode(String policyCode) {
        return jdbc.sql("""
                SELECT id, policy_code, title, department, tenant_id, access_scope,
                       active_version_id, status, created_at, updated_at
                FROM policies
                WHERE policy_code = :code
                """)
                .param("code", policyCode)
                .query(this::mapPolicy)
                .optional();
    }

    public PolicyRecord lockByIdForUpdate(UUID policyId) {
        return jdbc.sql("""
                SELECT id, policy_code, title, department, tenant_id, access_scope,
                       active_version_id, status, created_at, updated_at
                FROM policies
                WHERE id = :id
                FOR UPDATE
                """)
                .param("id", policyId)
                .query(this::mapPolicy)
                .single();
    }

    public void updateActiveVersion(UUID policyId, UUID versionId) {
        jdbc.sql("""
                UPDATE policies
                SET active_version_id = :versionId,
                    status = 'ACTIVE',
                    updated_at = now()
                WHERE id = :policyId
                """)
                .param("policyId", policyId)
                .param("versionId", versionId)
                .update();
    }

    public int retireByCode(String policyCode) {
        return jdbc.sql("""
                UPDATE policies
                SET status = 'RETIRED',
                    updated_at = now()
                WHERE policy_code = :code
                """)
                .param("code", policyCode)
                .update();
    }

    public List<PolicySummaryResponse> listSummaries() {
        return jdbc.sql("""
                SELECT p.id, p.policy_code, p.title, p.department, p.status,
                       p.active_version_id, pv.version_number, pv.effective_from, p.updated_at
                FROM policies p
                LEFT JOIN policy_versions pv ON pv.id = p.active_version_id
                ORDER BY p.policy_code ASC
                """)
                .query((rs, rowNum) -> {
                    Timestamp updatedAt = rs.getTimestamp("updated_at");
                    java.sql.Date effDate = rs.getDate("effective_from");
                    Integer verNum = rs.getObject("version_number", Integer.class);
                    return new PolicySummaryResponse(
                            rs.getObject("id", UUID.class),
                            rs.getString("policy_code"),
                            rs.getString("title"),
                            rs.getString("department"),
                            rs.getString("status"),
                            rs.getObject("active_version_id", UUID.class),
                            verNum,
                            effDate != null ? effDate.toLocalDate() : null,
                            updatedAt != null ? updatedAt.toInstant() : Instant.now()
                    );
                })
                .list();
    }

    private PolicyRecord mapPolicy(ResultSet rs, int rowNum) throws SQLException {
        return new PolicyRecord(
                rs.getObject("id", UUID.class),
                rs.getString("policy_code"),
                rs.getString("title"),
                rs.getString("department"),
                rs.getString("tenant_id"),
                rs.getString("access_scope"),
                rs.getObject("active_version_id", UUID.class),
                rs.getString("status"),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant()
        );
    }
}
