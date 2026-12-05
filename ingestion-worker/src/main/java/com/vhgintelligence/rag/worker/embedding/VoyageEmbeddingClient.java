package com.vhgintelligence.rag.worker.embedding;

import com.vhgintelligence.rag.worker.config.EmbeddingProperties;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Voyage AI implementation of {@link EmbeddingClient}. Calls
 * {@code POST /v1/embeddings} and validates that every returned vector matches the
 * configured model dimensions before it reaches pgvector. Selected when
 * {@code vhg.embedding.provider=voyage} (the default).
 */
@Component
@ConditionalOnProperty(prefix = "vhg.embedding", name = "provider", havingValue = "voyage", matchIfMissing = true)
public class VoyageEmbeddingClient implements EmbeddingClient {

    private static final Logger log = LoggerFactory.getLogger(VoyageEmbeddingClient.class);
    private static final int MAX_ATTEMPTS = 4;
    private static final long BASE_RETRY_DELAY_MILLIS = 1_000L;
    private static final long MAX_RETRY_DELAY_MILLIS = 30_000L;

    private final HttpClient httpClient;
    private final JsonMapper jsonMapper;
    private final EmbeddingProperties properties;
    private final URI endpoint;

    public VoyageEmbeddingClient(JsonMapper jsonMapper, EmbeddingProperties properties) {
        if (properties.apiKey() == null || properties.apiKey().isBlank()) {
            throw new IllegalStateException(
                    "Voyage embedding API key is not configured; set VHG_EMBEDDING_API_KEY");
        }
        if (properties.dimensions() <= 0) {
            throw new IllegalStateException("Voyage embedding dimensions must be positive");
        }
        this.jsonMapper = jsonMapper;
        this.properties = properties;
        this.endpoint = URI.create(trimTrailingSlash(properties.baseUrl()) + "/v1/embeddings");
        this.httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
        log.info("Voyage embedding client configured: model={} dimensions={} inputType={} endpoint={}",
                properties.model(), properties.dimensions(), properties.inputType(), endpoint);
    }

    @Override
    public List<List<Double>> embed(List<String> texts, UUID tenantId, UUID documentId) {
        if (texts.isEmpty()) {
            return List.of();
        }
        String requestBody = buildRequestBody(texts);
        HttpRequest request = HttpRequest.newBuilder(endpoint)
                .timeout(Duration.ofSeconds(60))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + properties.apiKey())
                .POST(HttpRequest.BodyPublishers.ofString(requestBody))
                .build();

        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            HttpResponse<String> response;
            try {
                response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                log.error("Voyage embedding request interrupted: tenantId={} documentId={} textCount={}",
                        tenantId, documentId, texts.size(), ex);
                throw new IllegalStateException("Voyage embedding request interrupted", ex);
            } catch (IOException ex) {
                if (attempt == MAX_ATTEMPTS) {
                    log.error("Voyage embedding request failed after retries: tenantId={} documentId={} textCount={} attempts={}",
                            tenantId, documentId, texts.size(), attempt, ex);
                    throw new IllegalStateException("Voyage embedding request failed", ex);
                }
                long delayMillis = backoffMillis(attempt);
                log.warn("Voyage embedding request failed, retrying: tenantId={} documentId={} attempt={} reason={} delayMillis={}",
                        tenantId, documentId, attempt, ex.getClass().getSimpleName(), delayMillis);
                sleep(delayMillis);
                continue;
            }

            int status = response.statusCode();
            if (status == 200) {
                List<List<Double>> vectors = parse(response.body(), texts.size());
                log.info("Voyage embedding batch completed: tenantId={} documentId={} model={} textCount={} dimensions={}",
                        tenantId, documentId, properties.model(), texts.size(), properties.dimensions());
                return vectors;
            }
            if (status == 429 || status >= 500) {
                if (attempt == MAX_ATTEMPTS) {
                    log.error("Voyage embedding request rejected after retries: tenantId={} documentId={} textCount={} status={} attempts={}",
                            tenantId, documentId, texts.size(), status, attempt);
                    throw new IllegalStateException("Voyage embedding request failed with HTTP " + status);
                }
                long delayMillis = retryAfterMillis(response).orElse(backoffMillis(attempt));
                log.warn("Voyage embedding request throttled, retrying: tenantId={} documentId={} status={} attempt={} delayMillis={}",
                        tenantId, documentId, status, attempt, delayMillis);
                sleep(delayMillis);
                continue;
            }
            log.error("Voyage embedding request rejected: tenantId={} documentId={} textCount={} status={}",
                    tenantId, documentId, texts.size(), status);
            throw new IllegalStateException("Voyage embedding request failed with HTTP " + status);
        }
        throw new IllegalStateException("Voyage embedding request exhausted retries");
    }

    private String buildRequestBody(List<String> texts) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("input", texts);
        body.put("model", properties.model());
        body.put("input_type", properties.inputType());
        body.put("output_dimension", properties.dimensions());
        body.put("truncation", true);
        return jsonMapper.writeValueAsString(body);
    }

    private List<List<Double>> parse(String body, int expectedCount) {
        JsonNode root;
        try {
            root = jsonMapper.readTree(body);
        } catch (JacksonException ex) {
            throw new IllegalStateException("Voyage embedding response could not be parsed", ex);
        }
        JsonNode data = root == null ? null : root.path("data");
        if (data == null || !data.isArray() || data.size() != expectedCount) {
            throw new IllegalStateException("Voyage embedding response returned an unexpected result count");
        }
        List<List<Double>> vectors = new ArrayList<>(Collections.nCopies(expectedCount, null));
        for (int position = 0; position < data.size(); position++) {
            JsonNode item = data.get(position);
            int index = item.path("index").asInt(-1);
            JsonNode embedding = item.path("embedding");
            if (index < 0 || index >= expectedCount || vectors.get(index) != null || !embedding.isArray()) {
                throw new IllegalStateException("Voyage embedding response contained an invalid index");
            }
            List<Double> vector = new ArrayList<>(embedding.size());
            for (int dimension = 0; dimension < embedding.size(); dimension++) {
                double value = embedding.get(dimension).asDouble(Double.NaN);
                vector.add(value);
            }
            vectors.set(index, List.copyOf(vector));
        }
        for (List<Double> vector : vectors) {
            if (vector == null || vector.size() != properties.dimensions()
                    || vector.stream().anyMatch(value -> !Double.isFinite(value))) {
                throw new IllegalStateException("Voyage embedding response contained an invalid vector");
            }
        }
        return List.copyOf(vectors);
    }

    private Optional<Long> retryAfterMillis(HttpResponse<String> response) {
        return response.headers().firstValue("Retry-After")
                .flatMap(this::parseSeconds)
                .map(seconds -> Math.min(seconds * 1_000L, MAX_RETRY_DELAY_MILLIS));
    }

    private Optional<Long> parseSeconds(String value) {
        try {
            return Optional.of(Long.parseLong(value.trim()));
        } catch (NumberFormatException ex) {
            return Optional.empty();
        }
    }

    private long backoffMillis(int attempt) {
        return Math.min(BASE_RETRY_DELAY_MILLIS << (attempt - 1), MAX_RETRY_DELAY_MILLIS);
    }

    private void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Retry delay interrupted", ex);
        }
    }

    private static String trimTrailingSlash(String value) {
        return value != null && value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }
}
