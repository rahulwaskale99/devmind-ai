package com.devmind.ai.ai.openai;

import com.devmind.ai.ai.TokenEstimator;
import com.devmind.ai.common.AiProviderException;
import com.devmind.ai.config.AiProperties;
import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.time.Duration;
import java.util.function.Supplier;

public class OpenAiCompatibleSupport {
    private static final Logger log = LoggerFactory.getLogger(OpenAiCompatibleSupport.class);

    private final RestClient restClient;
    private final String apiKey;
    private final int maxAttempts;
    private final Duration retryDelay;

    public OpenAiCompatibleSupport(AiProperties.OpenAI properties) {
        if (properties.baseUrl() == null || properties.baseUrl().isBlank()) {
            throw new IllegalArgumentException("OpenAI base URL must not be blank");
        }
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(properties.connectTimeout());
        requestFactory.setReadTimeout(properties.readTimeout());
        this.restClient = RestClient.builder()
                .baseUrl(properties.baseUrl())
                .requestFactory(requestFactory)
                .build();
        this.apiKey = properties.apiKey();
        this.maxAttempts = properties.maxAttempts();
        this.retryDelay = properties.retryDelay();
    }

    public JsonNode postJson(String path, Object body) {
        return execute(() -> restClient.post()
                .uri(path)
                .headers(headers -> {
                    if (apiKey != null && !apiKey.isBlank()) {
                        headers.setBearerAuth(apiKey);
                    }
                })
                .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(JsonNode.class));
    }

    <T> T execute(Supplier<T> operation) {
        RuntimeException lastFailure = null;
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                return operation.get();
            } catch (RestClientResponseException ex) {
                lastFailure = ex;
                if (!isTransient(ex.getStatusCode().value()) || attempt == maxAttempts) {
                    break;
                }
            } catch (ResourceAccessException ex) {
                lastFailure = ex;
                if (attempt == maxAttempts) {
                    break;
                }
            }
            log.warn("Transient AI provider failure on attempt {}/{}", attempt, maxAttempts);
            pauseBeforeRetry(attempt);
        }
        throw new AiProviderException("AI provider request failed after bounded retries", lastFailure);
    }

    private boolean isTransient(int status) {
        return status == 429 || status >= 500;
    }

    private void pauseBeforeRetry(int failedAttempt) {
        try {
            Thread.sleep(retryDelay.multipliedBy(failedAttempt).toMillis());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new AiProviderException("AI provider retry interrupted", ex);
        }
    }
}
