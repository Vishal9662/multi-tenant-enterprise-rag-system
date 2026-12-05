package com.vhgintelligence.rag.service;

import com.vhgintelligence.rag.config.EmbeddingProperties;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Component
public class QueryEmbeddingClient {

    private static final Logger log = LoggerFactory.getLogger(QueryEmbeddingClient.class);
    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10)).build();
    private final JsonMapper jsonMapper;
    private final EmbeddingProperties properties;
    private final URI endpoint;

    public QueryEmbeddingClient(JsonMapper jsonMapper, EmbeddingProperties properties) {
        this.jsonMapper = jsonMapper;
        this.properties = properties;
        this.endpoint = URI.create(trimSlash(properties.baseUrl()) + "/v1/embeddings");
    }

    public List<Double> embed(String query, String tenantId) {
        if (properties.apiKey() == null || properties.apiKey().isBlank()) {
            log.warn("Query embedding skipped because the provider key is missing: tenantId={} model={} envVar=VHG_EMBEDDING_API_KEY",
                    tenantId, properties.model());
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Query embedding provider is not configured");
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("input", List.of(query));
        body.put("model", properties.model());
        body.put("input_type", properties.inputType());
        body.put("output_dimension", properties.dimensions());
        body.put("truncation", true);

        try {
            HttpRequest request = HttpRequest.newBuilder(endpoint)
                    .timeout(Duration.ofSeconds(45))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + properties.apiKey())
                    .POST(HttpRequest.BodyPublishers.ofString(jsonMapper.writeValueAsString(body)))
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                log.error("Query embedding provider failed: tenantId={} model={} status={}",
                        tenantId, properties.model(), response.statusCode());
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                        "Query embedding provider failed");
            }
            JsonNode vector = jsonMapper.readTree(response.body()).path("data").path(0).path("embedding");
            if (!vector.isArray() || vector.size() != properties.dimensions()) {
                throw new IllegalStateException("Embedding provider returned an invalid vector");
            }
            java.util.ArrayList<Double> result = new java.util.ArrayList<>(vector.size());
            for (JsonNode value : vector) {
                double dimension = value.asDouble(Double.NaN);
                if (!Double.isFinite(dimension)) {
                    throw new IllegalStateException("Embedding provider returned a non-finite vector value");
                }
                result.add(dimension);
            }
            log.info("Query embedding generated: tenantId={} model={} dimensions={}",
                    tenantId, properties.model(), result.size());
            return List.copyOf(result);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            log.error("Query embedding request interrupted: tenantId={} model={}",
                    tenantId, properties.model(), ex);
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Query embedding request interrupted", ex);
        } catch (IOException | JacksonException ex) {
            log.error("Query embedding request failed: tenantId={} model={} reason={}",
                    tenantId, properties.model(), ex.getClass().getSimpleName());
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                    "Query embedding request failed", ex);
        }
    }

    private static String trimSlash(String value) {
        return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }
}
