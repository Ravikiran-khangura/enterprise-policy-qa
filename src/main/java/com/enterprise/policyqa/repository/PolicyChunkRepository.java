package com.enterprise.policyqa.repository;

import com.enterprise.policyqa.domain.PolicyChunkDraft;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

@Repository
public class PolicyChunkRepository {

    private final JdbcClient jdbc;
    private final JdbcTemplate jdbcTemplate;
    private final JsonMapper jsonMapper;

    public PolicyChunkRepository(JdbcClient jdbc, JdbcTemplate jdbcTemplate, JsonMapper jsonMapper) {
        this.jdbc = jdbc;
        this.jdbcTemplate = jdbcTemplate;
        this.jsonMapper = jsonMapper;
    }

    public Map<String, float[]> findReusableEmbeddings(
            UUID policyId,
            String embeddingModel,
            Collection<String> chunkHashes
    ) {
        if (chunkHashes == null || chunkHashes.isEmpty()) {
            return Map.of();
        }
        Map<String, float[]> reusable = new HashMap<>();
        jdbc.sql("""
                SELECT DISTINCT ON (chunk_sha256)
                       chunk_sha256,
                       embedding::text AS vec_text
                FROM policy_chunks
                WHERE policy_id = :policyId
                  AND embedding_model = :model
                  AND chunk_sha256 IN (:hashes)
                ORDER BY chunk_sha256, created_at DESC
                """)
                .param("policyId", policyId)
                .param("model", embeddingModel)
                .param("hashes", chunkHashes)
                .query((rs, rowNum) -> {
                    reusable.put(
                            rs.getString("chunk_sha256").trim(),
                            parseVectorLiteral(rs.getString("vec_text"))
                    );
                    return null;
                })
                .list();
        return reusable;
    }

    public void batchInsert(
            UUID policyId,
            UUID policyVersionId,
            String embeddingModel,
            List<PolicyChunkDraft> chunks,
            List<float[]> embeddings
    ) {
        if (chunks.size() != embeddings.size()) {
            throw new IllegalArgumentException("Chunks and embeddings sizes must match");
        }
        String sql = """
                INSERT INTO policy_chunks (
                    policy_id, policy_version_id, chunk_index, section_path,
                    page_start, page_end, content, token_count, chunk_sha256,
                    embedding_model, embedding, metadata
                )
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::vector, ?::jsonb)
                ON CONFLICT (policy_version_id, chunk_index) DO NOTHING
                """;
        jdbcTemplate.batchUpdate(sql, new BatchPreparedStatementSetter() {
            @Override
            public void setValues(PreparedStatement ps, int i) throws SQLException {
                PolicyChunkDraft chunk = chunks.get(i);
                ps.setObject(1, policyId);
                ps.setObject(2, policyVersionId);
                ps.setInt(3, chunk.chunkIndex());
                ps.setString(4, chunk.sectionPath());
                ps.setObject(5, chunk.pageStart());
                ps.setObject(6, chunk.pageEnd());
                ps.setString(7, chunk.content());
                ps.setInt(8, chunk.tokenCount());
                ps.setString(9, chunk.chunkSha256());
                ps.setString(10, embeddingModel);
                ps.setString(11, toVectorLiteral(embeddings.get(i)));
                ps.setString(12, jsonMapper.writeValueAsString(chunk.metadata()));
            }

            @Override
            public int getBatchSize() {
                return chunks.size();
            }
        });
    }

    public static String toVectorLiteral(float[] vector) {
        StringBuilder sb = new StringBuilder(vector.length * 10 + 2);
        sb.append('[');
        for (int i = 0; i < vector.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(vector[i]);
        }
        sb.append(']');
        return sb.toString();
    }

    public static float[] parseVectorLiteral(String literal) {
        String trimmed = literal.trim();
        if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
            trimmed = trimmed.substring(1, trimmed.length() - 1);
        }
        if (trimmed.isEmpty()) {
            return new float[0];
        }
        String[] parts = trimmed.split(",");
        float[] values = new float[parts.length];
        for (int i = 0; i < parts.length; i++) {
            values[i] = Float.parseFloat(parts[i].trim());
        }
        return values;
    }
}
