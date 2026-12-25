package com.enterprise.policyqa.ingestion;

import static org.assertj.core.api.Assertions.assertThat;

import com.enterprise.policyqa.config.PolicyQaProperties;
import com.enterprise.policyqa.domain.PolicyChunkDraft;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.ai.document.Document;

class ClauseAwareChunkerTest {

    private final ClauseAwareChunker chunker = new ClauseAwareChunker(new PolicyQaProperties(
            new PolicyQaProperties.Storage("./data"),
            new PolicyQaProperties.Embedding("gemini-embedding-001", 1536, 50, 2, 100),
            new PolicyQaProperties.Chunking(80, 120, 20),
            new PolicyQaProperties.Retrieval(8, 30, 0.45, 60, 100, 20000, "relaxed_order"),
            new PolicyQaProperties.Cache(Duration.ofHours(24), Duration.ofDays(7), Duration.ofMinutes(5), Duration.ofHours(24)),
            new PolicyQaProperties.RateLimit(30)
    ));

    @Test
    void preservesHeadingHierarchyAndExtractsReferences() {
        String markdown = """
                # Global Leave Policy

                ## 3. Family Leave

                ### 3.1 Parental Leave

                Full-time employees receive 16 weeks of paid parental leave.
                Contractors are covered under HR-CONT-004. See Section 3.2 for notice rules.
                """;
        Document doc = new Document(markdown, Map.of("page_number", 4));

        List<PolicyChunkDraft> chunks = chunker.chunk(
                "HR-LEAVE-001",
                "Global Leave Policy",
                2,
                LocalDate.of(2027, 1, 1),
                List.of(doc)
        );

        assertThat(chunks).hasSize(1);
        PolicyChunkDraft chunk = chunks.getFirst();
        assertThat(chunk.sectionPath()).isEqualTo("Global Leave Policy > 3. Family Leave > 3.1 Parental Leave");
        assertThat(chunk.pageStart()).isEqualTo(4);
        assertThat(chunk.content()).startsWith(
                "[Policy: HR-LEAVE-001 | Title: Global Leave Policy | Version: v2 | Effective: 2027-01-01"
        );
        @SuppressWarnings("unchecked")
        List<String> refs = (List<String>) chunk.metadata().get("references");
        assertThat(refs).containsExactlyInAnyOrder("HR-CONT-004", "Section 3.2");
    }

    @Test
    void chunkHashIsStableAcrossPolicyVersionBumpsForIncrementalReuse() {
        Document doc = new Document("## 2. PTO\n\nEmployees accrue 20 days per year.", Map.of("page_number", 2));

        PolicyChunkDraft v1 = chunker.chunk("HR-LEAVE-001", "Leave Policy", 1, LocalDate.of(2026, 1, 1), List.of(doc))
                .getFirst();
        PolicyChunkDraft v2 = chunker.chunk("HR-LEAVE-001", "Leave Policy", 2, LocalDate.of(2027, 1, 1), List.of(doc))
                .getFirst();

        assertThat(v1.chunkSha256()).isEqualTo(v2.chunkSha256());
        assertThat(v1.content()).contains("Version: v1");
        assertThat(v2.content()).contains("Version: v2");
    }

    @Test
    void repeatsMarkdownTableHeaderWhenSplittingLargeTable() {
        StringBuilder table = new StringBuilder("## 4. Approval Limits\n\n| Leave Type | Duration | Approver |\n| --- | --- | --- |\n");
        for (int i = 1; i <= 25; i++) {
            table.append("| Leave Category ").append(i).append(" | Up to ").append(i).append(" days | Regional Director and HR Partner |\n");
        }
        Document doc = new Document(table.toString(), Map.of("page_number", 9));

        List<PolicyChunkDraft> chunks = chunker.chunk(
                "HR-LEAVE-001", "Leave Policy", 1, LocalDate.of(2027, 1, 1), List.of(doc)
        );

        assertThat(chunks.size()).isGreaterThan(1);
        for (PolicyChunkDraft chunk : chunks) {
            assertThat(chunk.content()).contains("| Leave Type | Duration | Approver |");
            assertThat(chunk.metadata()).containsEntry("contains_table", true);
        }
    }
}
