package com.vhgintelligence.rag.worker;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

@Component
public class BgeM3EmbeddingClient {

    private static final Logger log = LoggerFactory.getLogger(BgeM3EmbeddingClient.class);
    private static final int EXPECTED_DIMENSIONS = 1024;

    private final HttpClient httpClient;
    private final JsonMapper jsonMapper;
    private final URI endpoint;
    private final String expectedModel;

    public BgeM3EmbeddingClient(JsonMapper jsonMapper,
                                @Value("${vhg.embedding.endpoint}") String endpoint,
                                @Value("${vhg.embedding.model:BAAI/bge-m3}") String expectedModel) {
        this.jsonMapper = jsonMapper;
        this.endpoint = URI.create(endpoint.endsWith("/") ? endpoint + "embed" : endpoint + "/embed");
        this.expectedModel = expectedModel;
        this.httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    }

    public List<List<Double>> embed(List<String> texts, UUID tenantId, UUID documentId) {
        try {
            String requestBody = jsonMapper.writeValueAsString(new EmbedRequest(texts));
            HttpRequest request = HttpRequest.newBuilder(endpoint)
                    .timeout(Duration.ofMinutes(5))
                    .header("Content-Type", "application/json")
                    .header("X-Tenant-Id", tenantId.toString())
                    .header("X-Document-Id", documentId.toString())
                    .POST(HttpRequest.BodyPublishers.ofString(requestBody))
                    .build();
            HttpResponse<String> response = httpClient.send(request,
                    HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                throw new IllegalStateException("Embedding service returned HTTP " + response.statusCode());
            }

            EmbedResponse result = jsonMapper.readValue(response.body(), EmbedResponse.class);
            if (!expectedModel.equals(result.model()) || result.dimensions() != EXPECTED_DIMENSIONS
                    || result.embeddings() == null || result.embeddings().size() != texts.size()) {
                throw new IllegalStateException("Embedding service model, dimensions, or result count mismatch");
            }
            for (List<Double> vector : result.embeddings()) {
                if (vector.size() != EXPECTED_DIMENSIONS || vector.stream().anyMatch(value -> !Double.isFinite(value))) {
                    throw new IllegalStateException("Embedding service returned an invalid vector");
                }
            }
            log.info("Embedding batch completed: tenantId={} documentId={} textCount={} dimensions={}",
                    tenantId, documentId, texts.size(), EXPECTED_DIMENSIONS);
            return result.embeddings();
        } catch (IOException | InterruptedException | JacksonException ex) {
            if (ex instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            log.error("Embedding request failed: tenantId={} documentId={} textCount={}",
                    tenantId, documentId, texts.size(), ex);
            throw new IllegalStateException("BGE-M3 embedding request failed", ex);
        }
    }

    private record EmbedRequest(List<String> texts) {
    }

    private record EmbedResponse(String model, int dimensions, List<List<Double>> embeddings) {
    }
}
