package com.enterprise.policyqa.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.enterprise.policyqa.config.PolicyQaProperties;
import com.enterprise.policyqa.domain.PolicyChunkDraft;
import com.enterprise.policyqa.domain.PolicyLifecycleStatus;
import com.enterprise.policyqa.domain.PolicyRecord;
import com.enterprise.policyqa.domain.PolicyVersionRecord;
import com.enterprise.policyqa.domain.RetrievedChunk;
import com.enterprise.policyqa.ingestion.HashingUtils;
import com.enterprise.policyqa.repository.PolicyChunkRepository;
import com.enterprise.policyqa.repository.PolicyRepository;
import com.enterprise.policyqa.repository.PolicyVersionRepository;
import com.enterprise.policyqa.retrieval.HybridPolicyRepository;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.json.JsonMapper;

@Testcontainers(disabledWithoutDocker = true)
class HybridRetrievalIntegrationTest {

    @Container
    @SuppressWarnings("resource")
    static PostgreSQLContainer postgres = new PostgreSQLContainer(
            DockerImageName.parse("pgvector/pgvector:pg17").asCompatibleSubstituteFor("postgres")
    )
            .withDatabaseName("policyqa_test")
            .withUsername("test")
            .withPassword("test");

    private PolicyRepository policyRepository;
    private PolicyVersionRepository versionRepository;
    private PolicyChunkRepository chunkRepository;
    private HybridPolicyRepository hybridRepository;
    private TransactionTemplate txTemplate;

    @BeforeEach
    @SuppressWarnings("unused")
    void setUp() {
        DriverManagerDataSource ds = new DriverManagerDataSource(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()
        );
        Flyway.configure().dataSource(ds).locations("classpath:db/migration").load().migrate();

        JdbcClient jdbc = JdbcClient.create(ds);
        JdbcTemplate jdbcTemplate = new JdbcTemplate(ds);
        PlatformTransactionManager txManager = new DataSourceTransactionManager(ds);
        this.txTemplate = new TransactionTemplate(txManager);

        this.policyRepository = new PolicyRepository(jdbc);
        this.versionRepository = new PolicyVersionRepository(jdbc);
        this.chunkRepository = new PolicyChunkRepository(jdbc, jdbcTemplate, JsonMapper.builder().build());

        PolicyQaProperties props = new PolicyQaProperties(
                new PolicyQaProperties.Storage("./data"),
                new PolicyQaProperties.Embedding("gemini-embedding-001", 1536, 50, 1, 50),
                new PolicyQaProperties.Chunking(420, 900, 80),
                new PolicyQaProperties.Retrieval(5, 20, 0.4, 60, 100, 20000, "relaxed_order"),
                new PolicyQaProperties.Cache(Duration.ofHours(1), Duration.ofHours(1), Duration.ofMinutes(1), Duration.ofHours(1)),
                new PolicyQaProperties.RateLimit(30)
        );
        this.hybridRepository = new HybridPolicyRepository(jdbc, props);
    }

    @Test
    void returnsOnlyActiveVersionChunksAcrossAtomicCutoverAndRollback() {
        float[] vec = unitVector1536(0);

        PolicyRecord policy = policyRepository.upsertPolicy("HR-LEAVE-TEST", "Leave Policy", "HR");
        PolicyVersionRecord v1 = versionRepository.insert(
                policy.id(), 1, PolicyLifecycleStatus.STAGED, "v1.md", "text/markdown",
                "file:///v1.md", HashingUtils.sha256Hex("v1"), LocalDate.of(2025, 1, 1), null,
                "gemini-embedding-001", 1536, "tester"
        );
        chunkRepository.batchInsert(
                policy.id(),
                v1.id(),
                "gemini-embedding-001",
                List.of(new PolicyChunkDraft(
                        0, "2. PTO", 1, 1, "Employees receive 15 days of annual PTO.",
                        10, HashingUtils.sha256Hex("v1-chunk"), Map.of()
                )),
                List.of(vec)
        );

        versionRepository.markActiveAndSupersedeOthers(policy.id(), v1.id());
        policyRepository.updateActiveVersion(policy.id(), v1.id());

        // Stage & activate v2
        PolicyVersionRecord v2 = versionRepository.insert(
                policy.id(), 2, PolicyLifecycleStatus.STAGED, "v2.md", "text/markdown",
                "file:///v2.md", HashingUtils.sha256Hex("v2"), LocalDate.of(2025, 1, 1), null,
                "gemini-embedding-001", 1536, "tester"
        );
        chunkRepository.batchInsert(
                policy.id(),
                v2.id(),
                "gemini-embedding-001",
                List.of(new PolicyChunkDraft(
                        0, "2. PTO", 1, 1, "Employees receive 20 days of annual PTO.",
                        10, HashingUtils.sha256Hex("v2-chunk"), Map.of()
                )),
                List.of(vec)
        );
        versionRepository.markActiveAndSupersedeOthers(policy.id(), v2.id());
        policyRepository.updateActiveVersion(policy.id(), v2.id());

        List<RetrievedChunk> activeHits = txTemplate.execute(
                status -> hybridRepository.search("annual PTO days", vec, "HR", LocalDate.of(2026, 6, 1))
        );
        assertThat(activeHits).hasSize(1);
        assertThat(activeHits.getFirst().versionNumber()).isEqualTo(2);
        assertThat(activeHits.getFirst().content()).contains("20 days");

        // Rollback to v1
        versionRepository.markActiveAndSupersedeOthers(policy.id(), v1.id());
        policyRepository.updateActiveVersion(policy.id(), v1.id());

        List<RetrievedChunk> rolledBackHits = txTemplate.execute(
                status -> hybridRepository.search("annual PTO days", vec, "HR", LocalDate.of(2026, 6, 1))
        );
        assertThat(rolledBackHits).hasSize(1);
        assertThat(rolledBackHits.getFirst().versionNumber()).isEqualTo(1);
        assertThat(rolledBackHits.getFirst().content()).contains("15 days");
    }

    private float[] unitVector1536(int activeIndex) {
        float[] vec = new float[1536];
        vec[activeIndex] = 1.0f;
        return vec;
    }
}
