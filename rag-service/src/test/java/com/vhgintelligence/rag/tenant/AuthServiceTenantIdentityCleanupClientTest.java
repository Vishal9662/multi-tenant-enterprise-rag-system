package com.vhgintelligence.rag.tenant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.vhgintelligence.rag.config.AuthServiceClientProperties;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class AuthServiceTenantIdentityCleanupClientTest {

    private HttpServer server;
    private final AtomicInteger tokenRequests = new AtomicInteger();
    private final AtomicInteger cleanupRequests = new AtomicInteger();
    private final AtomicReference<String> lastAuthorization = new AtomicReference<>();

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void fetchesClientCredentialsTokenCachesItAndParsesCleanupResult() {
        UUID tenantId = UUID.randomUUID();
        String basic = Base64.getEncoder().encodeToString(
                "svc:secret".getBytes(StandardCharsets.UTF_8));
        server.createContext("/oauth2/token", exchange -> {
            tokenRequests.incrementAndGet();
            assertThat(exchange.getRequestMethod()).isEqualTo("POST");
            assertThat(exchange.getRequestHeaders().getFirst("Authorization"))
                    .isEqualTo("Basic " + basic);
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            assertThat(body).contains("grant_type=client_credentials")
                    .contains("scope=internal.tenant-cleanup");
            respond(exchange, 200,
                    "{\"access_token\":\"token-1\",\"expires_in\":300,\"token_type\":\"Bearer\"}");
        });
        server.createContext("/api/v1/auth/internal/tenants/" + tenantId + "/cleanup", exchange -> {
            cleanupRequests.incrementAndGet();
            lastAuthorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            respond(exchange, 200, "{\"tenantId\":\"" + tenantId + "\",\"membershipsRemoved\":2,"
                    + "\"invitationsRemoved\":1,\"rolesRemoved\":1,\"authorizationsRemoved\":3,"
                    + "\"consentsRemoved\":1}");
        });
        AuthServiceTenantIdentityCleanupClient client = client();

        TenantIdentityCleanupClient.CleanupResult first = client.cleanup(tenantId);
        TenantIdentityCleanupClient.CleanupResult second = client.cleanup(tenantId);

        assertThat(first.membershipsRemoved()).isEqualTo(2);
        assertThat(first.invitationsRemoved()).isEqualTo(1);
        assertThat(first.rolesRemoved()).isEqualTo(1);
        assertThat(first.authorizationsRemoved()).isEqualTo(3);
        assertThat(first.consentsRemoved()).isEqualTo(1);
        assertThat(second.membershipsRemoved()).isEqualTo(2);
        assertThat(tokenRequests).hasValue(1);
        assertThat(cleanupRequests).hasValue(2);
        assertThat(lastAuthorization).hasValue("Bearer token-1");
    }

    @Test
    void refreshesTheTokenOnceWhenCleanupReturnsUnauthorized() {
        UUID tenantId = UUID.randomUUID();
        server.createContext("/oauth2/token", exchange -> {
            int count = tokenRequests.incrementAndGet();
            respond(exchange, 200,
                    "{\"access_token\":\"token-" + count + "\",\"expires_in\":300}");
        });
        server.createContext("/api/v1/auth/internal/tenants/" + tenantId + "/cleanup", exchange -> {
            int count = cleanupRequests.incrementAndGet();
            if (count == 1) {
                respond(exchange, 401, "{\"error\":\"invalid_token\"}");
                return;
            }
            lastAuthorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            respond(exchange, 200, "{\"membershipsRemoved\":0,\"invitationsRemoved\":0,"
                    + "\"rolesRemoved\":0,\"authorizationsRemoved\":0,\"consentsRemoved\":0}");
        });
        AuthServiceTenantIdentityCleanupClient client = client();

        TenantIdentityCleanupClient.CleanupResult result = client.cleanup(tenantId);

        assertThat(result.membershipsRemoved()).isZero();
        assertThat(tokenRequests).hasValue(2);
        assertThat(cleanupRequests).hasValue(2);
        assertThat(lastAuthorization).hasValue("Bearer token-2");
    }

    @Test
    void failsWhenTokenEndpointErrors() {
        UUID tenantId = UUID.randomUUID();
        server.createContext("/oauth2/token", exchange -> respond(exchange, 401, "{}"));
        assertThatThrownBy(() -> client().cleanup(tenantId))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("token request failed with status 401");
    }

    @Test
    void failsWhenCleanupEndpointErrors() {
        UUID tenantId = UUID.randomUUID();
        server.createContext("/oauth2/token", exchange -> respond(exchange, 200,
                "{\"access_token\":\"token\",\"expires_in\":300}"));
        server.createContext("/api/v1/auth/internal/tenants/" + tenantId + "/cleanup",
                exchange -> respond(exchange, 503, "{}"));
        assertThatThrownBy(() -> client().cleanup(tenantId))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("status 503");
    }

    @Test
    void rejectsMissingConfiguration() {
        assertThatThrownBy(() -> new AuthServiceClientProperties("", "id", "secret"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("VHG_AUTH_SERVICE_URL");
        assertThatThrownBy(() -> new AuthServiceClientProperties("http://localhost", " ", "secret"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("VHG_AUTH_SERVICE_CLIENT_ID");
        assertThatThrownBy(() -> new AuthServiceClientProperties("http://localhost", "id", ""))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("VHG_AUTH_SERVICE_CLIENT_SECRET");
    }

    private AuthServiceTenantIdentityCleanupClient client() {
        String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
        return new AuthServiceTenantIdentityCleanupClient(JsonMapper.builder().build(),
                new AuthServiceClientProperties(baseUrl, "svc", "secret"));
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}
