package com.enterprise.policyqa.retrieval;

import com.enterprise.policyqa.domain.RetrievedChunk;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.ai.document.Document;
import org.springframework.ai.rag.Query;
import org.springframework.ai.rag.retrieval.search.DocumentRetriever;
import org.springframework.stereotype.Component;

/**
 * Spring AI DocumentRetriever adapter backed by HybridPolicyRepository (pgvector HNSW + FTS + RRF).
 */
@Component
public class HybridPolicyDocumentRetriever implements DocumentRetriever {

    public static final String CTX_DEPARTMENT = "department";
    public static final String CTX_AS_OF_DATE = "asOfDate";

    private final PolicyEmbeddingService embeddingService;
    private final HybridPolicyRepository hybridRepository;

    public HybridPolicyDocumentRetriever(
            PolicyEmbeddingService embeddingService,
            HybridPolicyRepository hybridRepository
    ) {
        this.embeddingService = embeddingService;
        this.hybridRepository = hybridRepository;
    }

    @Override
    public List<Document> retrieve(Query query) {
        String department = (String) query.context().get(CTX_DEPARTMENT);
        LocalDate asOfDate = (LocalDate) query.context().get(CTX_AS_OF_DATE);
        return retrieveChunks(query.text(), department, asOfDate).stream()
                .map(HybridPolicyDocumentRetriever::toDocument)
                .toList();
    }

    public List<RetrievedChunk> retrieveChunks(String queryText, String department, LocalDate asOfDate) {
        float[] queryVector = embeddingService.embedQuery(queryText);
        return hybridRepository.search(queryText, queryVector, department, asOfDate);
    }

    public static Document toDocument(RetrievedChunk chunk) {
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("chunkId", chunk.chunkId().toString());
        metadata.put("policyCode", chunk.policyCode());
        metadata.put("policyTitle", chunk.policyTitle());
        metadata.put("versionNumber", chunk.versionNumber());
        metadata.put("effectiveFrom", chunk.effectiveFrom().toString());
        metadata.put("sectionPath", chunk.sectionPath());
        if (chunk.pageStart() != null) {
            metadata.put("pageStart", chunk.pageStart());
        }
        if (chunk.pageEnd() != null) {
            metadata.put("pageEnd", chunk.pageEnd());
        }
        metadata.put("rrfScore", chunk.rrfScore());

        String formattedContent = """
                <excerpt chunkId="%s" policyCode="%s" version="%d" section="%s" pageStart="%s" pageEnd="%s">
                %s
                </excerpt>
                """.formatted(
                chunk.chunkId(),
                chunk.policyCode(),
                chunk.versionNumber(),
                chunk.sectionPath(),
                chunk.pageStart() == null ? "" : chunk.pageStart(),
                chunk.pageEnd() == null ? "" : chunk.pageEnd(),
                chunk.content()
        );
        return new Document(chunk.chunkId().toString(), formattedContent, metadata);
    }
}
