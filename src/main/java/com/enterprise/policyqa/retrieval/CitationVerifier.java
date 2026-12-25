package com.enterprise.policyqa.retrieval;

import com.enterprise.policyqa.api.dto.PolicyCitation;
import com.enterprise.policyqa.domain.RetrievedChunk;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * Verifies every citation returned by the LLM against the exact set of retrieved chunks,
 * stripping hallucinated chunk IDs and normalizing metadata from the database source of truth.
 */
@Component
public class CitationVerifier {

    public VerificationResult verify(
            List<PolicyCitation> modelCitations,
            List<RetrievedChunk> retrievedChunks
    ) {
        if (modelCitations == null || modelCitations.isEmpty()) {
            return new VerificationResult(List.of(), 0);
        }
        Map<UUID, RetrievedChunk> byId = retrievedChunks.stream()
                .collect(Collectors.toMap(chunk -> chunk.chunkId(), Function.identity(), (a, b) -> a));

        List<PolicyCitation> verified = new ArrayList<>();
        Set<UUID> seen = new LinkedHashSet<>();
        int stripped = 0;

        for (PolicyCitation raw : modelCitations) {
            if (raw == null || raw.chunkId() == null) {
                stripped++;
                continue;
            }
            RetrievedChunk source = byId.get(raw.chunkId());
            if (source == null) {
                stripped++;
                continue;
            }
            if (!seen.add(source.chunkId())) {
                continue;
            }
            String excerpt = (raw.excerpt() != null && !raw.excerpt().isBlank())
                    ? raw.excerpt().trim()
                    : truncate(source.content(), 280);
            verified.add(new PolicyCitation(
                    source.chunkId(),
                    source.policyCode(),
                    source.policyTitle(),
                    source.versionNumber(),
                    source.effectiveFrom(),
                    source.sectionPath(),
                    source.pageStart(),
                    source.pageEnd(),
                    source.rrfScore(),
                    excerpt
            ));
        }
        return new VerificationResult(verified, stripped);
    }

    private String truncate(String text, int maxLen) {
        if (text == null || text.length() <= maxLen) {
            return text == null ? "" : text;
        }
        return text.substring(0, maxLen) + "...";
    }

    public record VerificationResult(List<PolicyCitation> citations, int strippedCount) {}
}
