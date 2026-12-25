package com.enterprise.policyqa.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.openai.core.http.Headers;
import com.openai.errors.RateLimitException;
import com.enterprise.policyqa.retrieval.PolicyQaService;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;

class GlobalExceptionHandlerTest {

    @Test
    void reportsProviderRateLimitWithActionableMessage() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();

        RateLimitException exception = RateLimitException.builder().headers(Headers.builder().build()).build();
        ProblemDetail detail = handler.handleOpenAiRateLimit(exception);

        assertThat(detail.getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS.value());
        assertThat(detail.getTitle()).isEqualTo("AI Provider Usage Limit");
        assertThat(detail.getDetail()).contains("billing balance", "rate limits");
    }

    @Test
    void reportsProviderTimeoutAsGatewayTimeout() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();
        ProblemDetail detail = handler.handleProviderTimeout(
                new PolicyQaService.AiProviderTimeoutException("Provider timed out", new java.net.SocketTimeoutException())
        );

        assertThat(detail.getStatus()).isEqualTo(HttpStatus.GATEWAY_TIMEOUT.value());
        assertThat(detail.getTitle()).isEqualTo("AI Provider Timed Out");
    }

    @Test
    void reportsProviderQuotaAsTooManyRequests() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();
        ProblemDetail detail = handler.handleProviderQuota(
                new PolicyQaService.AiProviderQuotaException("Provider quota reached", new RuntimeException())
        );

        assertThat(detail.getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS.value());
        assertThat(detail.getDetail()).contains("quota");
    }

    @Test
    void reportsUnavailableModelAsBadGateway() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();
        ProblemDetail detail = handler.handleProviderModelUnavailable(
                new PolicyQaService.AiProviderModelException("Model unavailable", new RuntimeException())
        );

        assertThat(detail.getStatus()).isEqualTo(HttpStatus.BAD_GATEWAY.value());
        assertThat(detail.getTitle()).isEqualTo("AI Model Unavailable");
    }
}