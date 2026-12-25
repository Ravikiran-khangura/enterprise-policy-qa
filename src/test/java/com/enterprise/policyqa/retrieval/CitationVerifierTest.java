package com.enterprise.policyqa.retrieval;

import static org.assertj.core.api.Assertions.assertThat;

import com.enterprise.policyqa.api.dto.PolicyCitation;
import com.enterprise.policyqa.domain.RetrievedChunk;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CitationVerifierTest {

    private final CitationVerifier verifier = new CitationVerifier();

    @Test
    void stripsHallucinatedChunkIdsAndOverwritesMetadataFromSource() {
        UUID realId = UUID.randomUUID();
        UUID fakeId = UUID.randomUUID();

        RetrievedChunk source = new RetrievedChunk(
                realId,
                "HR-LEAVE-001",
                "Global Leave Policy",
                4,
                LocalDate.of(2027, 1, 1),
                "3. Family Leave > 3.1 Parental Leave",
                11,
                12,
                "Full-time employees receive 16 weeks of paid parental leave.",
                0.031,
                0.88,
                0.42
        );

        PolicyCitation modelValid = new PolicyCitation(
                realId, "WRONG-CODE", "Wrong Title", 99, LocalDate.of(1999, 1, 1),
                "Fake section", 1, 1, 0.99, "16 weeks of paid parental leave"
        );
        PolicyCitation modelHallucinated = new PolicyCitation(
                fakeId, "HR-LEAVE-001", "Global Leave Policy", 4, LocalDate.of(2027, 1, 1),
                "9. Fake", 99, 99, 0.99, "Made up rule"
        );

        CitationVerifier.VerificationResult result = verifier.verify(
                List.of(modelValid, modelHallucinated, modelValid),
                List.of(source)
        );

        assertThat(result.strippedCount()).isEqualTo(1);
        assertThat(result.citations()).hasSize(1);
        PolicyCitation verified = result.citations().getFirst();
        assertThat(verified.policyCode()).isEqualTo("HR-LEAVE-001");
        assertThat(verified.versionNumber()).isEqualTo(4);
        assertThat(verified.sectionPath()).isEqualTo("3. Family Leave > 3.1 Parental Leave");
        assertThat(verified.pageStart()).isEqualTo(11);
        assertThat(verified.excerpt()).isEqualTo("16 weeks of paid parental leave");
    }
}
