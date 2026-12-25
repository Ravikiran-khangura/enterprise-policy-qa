package com.enterprise.policyqa.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.openai.core.http.Headers;
import com.openai.errors.RateLimitException;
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
}