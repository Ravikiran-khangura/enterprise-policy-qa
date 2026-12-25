package com.enterprise.policyqa.api.dto;

import java.util.List;

public record ChatModelOptionsResponse(String defaultModel, List<String> models) {}