package com.enterprise.policyqa.api;

import com.enterprise.policyqa.api.dto.IngestionJobResponse;
import com.enterprise.policyqa.domain.IngestionJobRecord;
import com.enterprise.policyqa.ingestion.PolicyLifecycleService;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/ingestion-jobs")
public class IngestionJobController {

    private final PolicyLifecycleService lifecycleService;

    public IngestionJobController(PolicyLifecycleService lifecycleService) {
        this.lifecycleService = lifecycleService;
    }

    @GetMapping("/{jobId}")
    public IngestionJobResponse getJob(@PathVariable UUID jobId) {
        IngestionJobRecord job = lifecycleService.getJob(jobId);
        return new IngestionJobResponse(
                job.id(),
                job.policyVersionId(),
                job.status(),
                job.stage(),
                job.attemptCount(),
                job.totalChunks(),
                job.embeddedChunks(),
                job.errorMessage(),
                job.startedAt(),
                job.finishedAt(),
                job.createdAt()
        );
    }
}
