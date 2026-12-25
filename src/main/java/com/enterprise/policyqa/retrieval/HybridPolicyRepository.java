package com.enterprise.policyqa.retrieval;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import com.enterprise.policyqa.config.PolicyQaProperties;
import com.enterprise.policyqa.domain.RetrievedChunk;
import com.enterprise.policyqa.repository.PolicyChunkRepository;

/**
 * Executes hybrid dense (pgvector HNSW with 0.8+ iterative_scan) + lexical (PostgreSQL tsvector)
 * retrieval fused via Reciprocal Rank Fusion (RRF), strictly scoped to active & effective versions.
 */
@Repository
public class HybridPolicyRepository {

    private final JdbcClient jdbc;
    private final PolicyQaProperties.Retrieval config;

    public HybridPolicyRepository(JdbcClient jdbc, PolicyQaProperties properties) {
        this.jdbc = jdbc;
        this.config = properties.retrieval();
    }

    @Transactional(readOnly = true)
    public List<RetrievedChunk> search(
            String queryText,
            float[] queryVector,
            String department,
            LocalDate asOfDate
    ) {
        // Apply per-transaction pgvector 0.8+ iterative scan settings to prevent overfiltering.
        String safeScanMode = "strict_order".equalsIgnoreCase(config.iterativeScan())
                ? "strict_order"
                : "relaxed_order";
        jdbc.sql("SET LOCAL hnsw.iterative_scan = '" + safeScanMode + "'").update();
        jdbc.sql("SET LOCAL hnsw.ef_search = " + Math.max(10, config.hnswEfSearch())).update();
        jdbc.sql("SET LOCAL hnsw.max_scan_tuples = " + Math.max(1000, config.hnswMaxScanTuples())).update();

        String normalizedDept = (department == null || department.isBlank()) ? null : department.trim();
        LocalDate effectiveDate = asOfDate != null ? asOfDate : LocalDate.now();
        String vecLiteral = PolicyChunkRepository.toVectorLiteral(queryVector);

        return jdbc.sql("""
                WITH active_scope AS (
                    SELECT p.id AS policy_id,
                           p.policy_code,
                           p.title,
                           p.department,
                           pv.id AS version_id,
                           pv.version_number,
                           pv.effective_from
                    FROM policies p
                    JOIN policy_versions pv ON pv.id = p.active_version_id
                    WHERE p.status = 'ACTIVE'
                      AND pv.lifecycle_status = 'ACTIVE'
                      AND pv.effective_from <= :asOfDate
                      AND (pv.effective_to IS NULL OR pv.effective_to >= :asOfDate)
                      AND (:department IS NULL OR p.department = :department)
                ),
                dense AS (
                    SELECT c.id,
                           (1.0 - (c.embedding <=> :queryVec::vector)) AS cosine_sim,
                           ROW_NUMBER() OVER (ORDER BY c.embedding <=> :queryVec::vector) AS rnk
                    FROM policy_chunks c
                    JOIN active_scope s ON s.version_id = c.policy_version_id
                    ORDER BY c.embedding <=> :queryVec::vector
                    LIMIT :candidateLimit
                ),
                lexical AS (
                    SELECT c.id,
                           ts_rank_cd(c.search_vector, websearch_to_tsquery('english', :queryText)) AS fts_rank,
                           ROW_NUMBER() OVER (
                               ORDER BY ts_rank_cd(c.search_vector, websearch_to_tsquery('english', :queryText)) DESC
                           ) AS rnk
                    FROM policy_chunks c
                    JOIN active_scope s ON s.version_id = c.policy_version_id
                    WHERE c.search_vector @@ websearch_to_tsquery('english', :queryText)
                    ORDER BY fts_rank DESC
                    LIMIT :candidateLimit
                ),
                fused AS (
                    SELECT COALESCE(d.id, l.id) AS chunk_id,
                           COALESCE(1.0 / (:rrfK + d.rnk), 0.0)
                               + COALESCE(1.0 / (:rrfK + l.rnk), 0.0) AS rrf_score,
                           d.cosine_sim,
                           l.fts_rank
                    FROM dense d
                    FULL OUTER JOIN lexical l ON d.id = l.id
                )
                SELECT c.id,
                       s.policy_code,
                       s.title,
                       s.version_number,
                       s.effective_from,
                       c.section_path,
                       c.page_start,
                       c.page_end,
                       c.content,
                       f.rrf_score,
                       f.cosine_sim,
                       f.fts_rank
                FROM fused f
                JOIN policy_chunks c ON c.id = f.chunk_id
                JOIN active_scope s ON s.version_id = c.policy_version_id
                WHERE (f.cosine_sim IS NOT NULL AND f.cosine_sim >= :minCosine)
                   OR f.fts_rank IS NOT NULL
                ORDER BY f.rrf_score DESC
                LIMIT :topK
                """)
                .param("asOfDate", effectiveDate)
                .param("department", normalizedDept)
                .param("queryVec", vecLiteral)
                .param("queryText", queryText)
                .param("candidateLimit", config.candidateLimit())
                .param("rrfK", config.rrfK())
                .param("minCosine", config.minCosineThreshold())
                .param("topK", config.topK())
                .query((rs, rowNum) -> {
                    Number cosineValue = (Number) rs.getObject("cosine_sim");
                    Number ftsValue = (Number) rs.getObject("fts_rank");
                    Double cosine = cosineValue == null ? null : cosineValue.doubleValue();
                    Double fts = ftsValue == null ? null : ftsValue.doubleValue();
                    return new RetrievedChunk(
                            rs.getObject("id", UUID.class),
                            rs.getString("policy_code"),
                            rs.getString("title"),
                            rs.getInt("version_number"),
                            rs.getDate("effective_from").toLocalDate(),
                            rs.getString("section_path"),
                            rs.getObject("page_start", Integer.class),
                            rs.getObject("page_end", Integer.class),
                            rs.getString("content"),
                            rs.getDouble("rrf_score"),
                            cosine,
                            fts
                    );
                })
                .list();
    }
}
