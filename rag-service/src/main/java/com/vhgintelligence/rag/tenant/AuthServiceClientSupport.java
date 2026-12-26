package com.vhgintelligence.rag.tenant;

import com.vhgintelligence.rag.config.AuthServiceClientProperties;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Shared HTTP plumbing for internal auth-service calls: client-credentials token acquisition and
 * caching per scope, strict Basic authentication, and one retry after a 401 token rejection.
 * Secrets and access tokens are never logged.
 */
final class AuthServiceClientSupport {

    private static final Logger log = LoggerFactory.getLogger(AuthServiceClientSupport.class);
    private static final Duration TOKEN_MARGIN = Duration.ofSeconds(30);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(15);

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5)).build();
    private final JsonMapper jsonMapper;
    private final String baseUrl;
    private final URI tokenEndpoint;
    private final String basicCredentials;
    private final Map<String, CachedToken> tokens = new HashMap<>();

    AuthServiceClientSupport(JsonMapper jsonMapper, AuthServiceClientProperties properties) {
        this.jsonMapper = jsonMapper;
        this.baseUrl = properties.normalizedBaseUrl();
        this.tokenEndpoint = URI.create(baseUrl + "/oauth2/token");
        this.basicCredentials = Base64.getEncoder().encodeToString(
                (properties.clientId() + ":" + properties.clientSecret())
                        .getBytes(StandardCharsets.UTF_8));
    }

    URI endpoint(String path) {
        return URI.create(baseUrl + path);
    }

    /**
     * POSTs to an internal endpoint with a cached token for the scope, retrying once with a fresh
     * token when the first attempt is rejected with 401.
     */
    HttpResult post(String scope, URI uri, String jsonBody) throws IOException, InterruptedException {
        HttpResponse<String> response = send(scope, uri, jsonBody, false);
        if (response.statusCode() == 401) {
            response = send(scope, uri, jsonBody, true);
            return new HttpResult(response, true);
        }
        return new HttpResult(response, false);
    }

    private HttpResponse<String> send(String scope, URI uri, String jsonBody, boolean forceRefresh)
            throws IOException, InterruptedException {
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri)
                .timeout(REQUEST_TIMEOUT)
                .header("Authorization", "Bearer " + token(scope, forceRefresh))
                .header("Accept", "application/json");
        if (jsonBody == null) {
            builder.POST(HttpRequest.BodyPublishers.noBody());
        } else {
            builder.header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(jsonBody, StandardCharsets.UTF_8));
        }
        return httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private synchronized String token(String scope, boolean forceRefresh)
            throws IOException, InterruptedException {
        CachedToken cached = tokens.get(scope);
        if (!forceRefresh && cached != null && Instant.now().isBefore(cached.expiresAt())) {
            return cached.token();
        }
        String form = "grant_type=client_credentials&scope="
                + URLEncoder.encode(scope, StandardCharsets.UTF_8);
        HttpRequest request = HttpRequest.newBuilder(tokenEndpoint)
                .timeout(Duration.ofSeconds(10))
                .header("Authorization", "Basic " + basicCredentials)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form))
                .build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            log.error("Auth-service client-credentials token request failed: scope={} status={}",
                    scope, response.statusCode());
            throw new IllegalStateException(
                    "Auth-service token request failed with status " + response.statusCode());
        }
        JsonNode body;
        try {
            body = jsonMapper.readTree(response.body());
        } catch (JacksonException ex) {
            log.error("Auth-service token response was not valid JSON: scope={}", scope);
            throw new IllegalStateException("Auth-service token response was invalid", ex);
        }
        String token = body.path("access_token").asString("");
        long expiresIn = body.path("expires_in").asLong(300);
        if (token.isBlank()) {
            throw new IllegalStateException("Auth-service token response did not contain an access token");
        }
        Duration lifetime = Duration.ofSeconds(Math.max(1, expiresIn));
        Duration margin = lifetime.compareTo(TOKEN_MARGIN.multipliedBy(2)) > 0
                ? TOKEN_MARGIN : lifetime.dividedBy(2);
        tokens.put(scope, new CachedToken(token, Instant.now().plus(lifetime).minus(margin)));
        log.info("Obtained auth-service client-credentials token: scope={} expiresInSeconds={}",
                scope, expiresIn);
        return token;
    }

    record HttpResult(HttpResponse<String> response, boolean refreshed) {
    }

    private record CachedToken(String token, Instant expiresAt) {
    }
}
