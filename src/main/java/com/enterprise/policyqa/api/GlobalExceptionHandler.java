package com.enterprise.policyqa.api;

import com.enterprise.policyqa.retrieval.PolicyQaService;
import com.openai.errors.RateLimitException;
import java.net.URI;
import java.util.NoSuchElementException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(NoSuchElementException.class)
    public ProblemDetail handleNotFound(NoSuchElementException ex) {
        ProblemDetail detail = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, ex.getMessage());
        detail.setTitle("Resource Not Found");
        detail.setType(URI.create("https://policyqa.enterprise/errors/not-found"));
        return detail;
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ProblemDetail handleBadRequest(IllegalArgumentException ex) {
        ProblemDetail detail = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, ex.getMessage());
        detail.setTitle("Invalid Request");
        detail.setType(URI.create("https://policyqa.enterprise/errors/bad-request"));
        return detail;
    }

    @ExceptionHandler(IllegalStateException.class)
    public ProblemDetail handleConflict(IllegalStateException ex) {
        ProblemDetail detail = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, ex.getMessage());
        detail.setTitle("Invalid State Transition");
        detail.setType(URI.create("https://policyqa.enterprise/errors/conflict"));
        return detail;
    }

    @ExceptionHandler(PolicyQaService.RateLimitExceededException.class)
    public ProblemDetail handleRateLimit(PolicyQaService.RateLimitExceededException ex) {
        ProblemDetail detail = ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS, ex.getMessage());
        detail.setTitle("Rate Limit Exceeded");
        detail.setType(URI.create("https://policyqa.enterprise/errors/rate-limited"));
        return detail;
    }

    @ExceptionHandler(RateLimitException.class)
    public ProblemDetail handleOpenAiRateLimit(RateLimitException ex) {
        ProblemDetail detail = ProblemDetail.forStatusAndDetail(
                HttpStatus.TOO_MANY_REQUESTS,
                "The OpenAI API account has reached a usage limit. Check its billing balance and rate limits, then retry."
        );
        detail.setTitle("AI Provider Usage Limit");
        detail.setType(URI.create("https://policyqa.enterprise/errors/provider-rate-limited"));
        return detail;
    }

    @ExceptionHandler(PolicyQaService.AiProviderTimeoutException.class)
    public ProblemDetail handleProviderTimeout(PolicyQaService.AiProviderTimeoutException ex) {
        ProblemDetail detail = ProblemDetail.forStatusAndDetail(HttpStatus.GATEWAY_TIMEOUT, ex.getMessage());
        detail.setTitle("AI Provider Timed Out");
        detail.setType(URI.create("https://policyqa.enterprise/errors/provider-timeout"));
        return detail;
    }

    @ExceptionHandler(PolicyQaService.AiProviderQuotaException.class)
    public ProblemDetail handleProviderQuota(PolicyQaService.AiProviderQuotaException ex) {
        ProblemDetail detail = ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS, ex.getMessage());
        detail.setTitle("AI Provider Usage Limit");
        detail.setType(URI.create("https://policyqa.enterprise/errors/provider-rate-limited"));
        return detail;
    }

    @ExceptionHandler(PolicyQaService.AiProviderUnavailableException.class)
    public ProblemDetail handleProviderUnavailable(PolicyQaService.AiProviderUnavailableException ex) {
        ProblemDetail detail = ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, ex.getMessage());
        detail.setTitle("AI Provider Unavailable");
        detail.setType(URI.create("https://policyqa.enterprise/errors/provider-unavailable"));
        return detail;
    }

    @ExceptionHandler(PolicyQaService.AiProviderModelException.class)
    public ProblemDetail handleProviderModelUnavailable(PolicyQaService.AiProviderModelException ex) {
        ProblemDetail detail = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_GATEWAY, ex.getMessage());
        detail.setTitle("AI Model Unavailable");
        detail.setType(URI.create("https://policyqa.enterprise/errors/model-unavailable"));
        return detail;
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ProblemDetail handleValidation(MethodArgumentNotValidException ex) {
        String message = ex.getBindingResult().getFieldErrors().stream()
                .map(err -> err.getField() + ": " + err.getDefaultMessage())
                .reduce((a, b) -> a + "; " + b)
                .orElse("Validation failed");
        ProblemDetail detail = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, message);
        detail.setTitle("Validation Error");
        detail.setType(URI.create("https://policyqa.enterprise/errors/validation"));
        return detail;
    }
}
