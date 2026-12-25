package com.enterprise.policyqa.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;

public record QaAskRequest(
        @NotBlank @Size(max = 2000) String question,
        @Size(max = 64) String department,
        LocalDate asOfDate,
        @Size(max = 128) @Pattern(regexp = "[A-Za-z0-9][A-Za-z0-9._:/-]{0,127}") String model
) {}
