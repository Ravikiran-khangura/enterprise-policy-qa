package com.enterprise.policyqa.api;

import com.enterprise.policyqa.api.dto.PolicySummaryResponse;
import com.enterprise.policyqa.api.dto.PolicyUploadMetadata;
import com.enterprise.policyqa.api.dto.PolicyUploadResponse;
import com.enterprise.policyqa.ingestion.PolicyLifecycleService;
import jakarta.validation.Valid;
import java.io.IOException;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/policies")
public class PolicyController {

    private final PolicyLifecycleService lifecycleService;

    public PolicyController(PolicyLifecycleService lifecycleService) {
        this.lifecycleService = lifecycleService;
    }

    @PostMapping(value = "/{policyCode}/versions", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<PolicyUploadResponse> uploadVersion(
            @PathVariable String policyCode,
            @RequestPart("file") MultipartFile file,
            @Valid @RequestPart("metadata") PolicyUploadMetadata metadata
    ) throws IOException {
        PolicyUploadResponse response = lifecycleService.uploadNewVersion(policyCode, file, metadata);
        HttpStatus status = response.deduplicated() ? HttpStatus.OK : HttpStatus.ACCEPTED;
        return ResponseEntity.status(status).body(response);
    }

    @PostMapping("/{policyCode}/versions/{versionNumber}/activate")
    public PolicySummaryResponse activateVersion(
            @PathVariable String policyCode,
            @PathVariable int versionNumber
    ) {
        return lifecycleService.activateVersion(policyCode, versionNumber);
    }

    @GetMapping
    public List<PolicySummaryResponse> listPolicies() {
        return lifecycleService.listPolicies();
    }

    @DeleteMapping("/{policyCode}")
    public ResponseEntity<Void> retirePolicy(@PathVariable String policyCode) {
        lifecycleService.retirePolicy(policyCode);
        return ResponseEntity.noContent().build();
    }
}
