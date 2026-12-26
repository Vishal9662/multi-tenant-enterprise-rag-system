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
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class AuthServiceTenantIdentityProvisioningClientTest {

    private HttpServer server;
    private final AtomicInteger tokenRequests = new AtomicInteger();
    private final AtomicInteger provisionRequests = new AtomicInteger();
    private final AtomicReference<String> lastAuthorization = new AtomicReference<>();
    private final AtomicReference<String> lastBody = new AtomicReference<>();
    private final JsonMapper jsonMapper = JsonMapper.builder().build();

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
    void postsProvisioningRequestWithScopedTokenCachesTokenAndParsesResult() throws Exception {
        UUID tenantId = UUID.randomUUID();
        UUID invitationId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        String basic = Base64.getEncoder().encodeToString("svc:secret".getBytes(StandardCharsets.UTF_8));
        server.createContext("/oauth2/token", exchange -> {
            tokenRequests.incrementAndGet();
            assertThat(exchange.getRequestMethod()).isEqualTo("POST");
            assertThat(exchange.getRequestHeaders().getFirst("Authorization"))
                    .isEqualTo("Basic " + basic);
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            assertThat(body).contains("grant_type=client_credentials")
                    .contains("scope=internal.tenant-provisioning");
            respond(exchange, 200,
                    "{\"access_token\":\"token-1\",\"expires_in\":300,\"token_type\":\"Bearer\"}");
        });
        server.createContext("/api/v1/auth/internal/tenants/" + tenantId + "/provision", exchange -> {
            provisionRequests.incrementAndGet();
            lastAuthorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            assertThat(exchange.getRequestHeaders().getFirst("Content-Type"))
                    .contains("application/json");
            lastBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            respond(exchange, 200, "{\"tenantId\":\"" + tenantId + "\",\"rolesCreated\":2,"
                    + "\"initialAdmin\":{\"invitationId\":\"" + invitationId + "\",\"userId\":\""
                    + userId + "\",\"email\":\"admin@example.com\",\"status\":\"INVITED\","
                    + "\"roles\":[\"EDITOR\",\"TENANT_ADMIN\"]}}");
        });
        AuthServiceTenantIdentityProvisioningClient client = client();
        TenantIdentityProvisioningClient.ProvisionRequest request =
                new TenantIdentityProvisioningClient.ProvisionRequest(
                        List.of(new TenantIdentityProvisioningClient.RoleSpec("editor", "Edit documents")),
                        new TenantIdentityProvisioningClient.InitialAdmin(
                                "admin@example.com", List.of("editor")));

        TenantIdentityProvisioningClient.ProvisionResult first = client.provision(tenantId, request);
        TenantIdentityProvisioningClient.ProvisionResult second = client.provision(tenantId, request);

        assertThat(first.rolesCreated()).isEqualTo(2);
        assertThat(first.initialAdmin()).isNotNull();
        assertThat(first.initialAdmin().invitationId()).isEqualTo(invitationId);
        assertThat(first.initialAdmin().userId()).isEqualTo(userId);
        assertThat(first.initialAdmin().status()).isEqualTo("INVITED");
        assertThat(first.initialAdmin().roles()).containsExactly("EDITOR", "TENANT_ADMIN");
        assertThat(second.initialAdmin().status()).isEqualTo("INVITED");
        assertThat(tokenRequests).hasValue(1);
        assertThat(provisionRequests).hasValue(2);
        assertThat(lastAuthorization).hasValue("Bearer token-1");
        JsonNode sent = jsonMapper.readTree(lastBody.get());
        assertThat(sent.path("roles").get(0).path("name").asString()).isEqualTo("editor");
        assertThat(sent.path("roles").get(0).path("description").asString()).isEqualTo("Edit documents");
        assertThat(sent.path("initialAdmin").path("email").asString()).isEqualTo("admin@example.com");
        assertThat(sent.path("initialAdmin").path("roleNames").get(0).asString()).isEqualTo("editor");
    }

    @Test
    void parsesResponseWithoutInitialAdmin() throws Exception {
        UUID tenantId = UUID.randomUUID();
        server.createContext("/oauth2/token", exchange -> respond(exchange, 200,
                "{\"access_token\":\"token\",\"expires_in\":300}"));
        server.createContext("/api/v1/auth/internal/tenants/" + tenantId + "/provision",
                exchange -> respond(exchange, 200,
                        "{\"tenantId\":\"" + tenantId + "\",\"rolesCreated\":1,\"initialAdmin\":null}"));
        TenantIdentityProvisioningClient.ProvisionResult result = client().provision(tenantId,
                new TenantIdentityProvisioningClient.ProvisionRequest(List.of(), null));

        assertThat(result.rolesCreated()).isEqualTo(1);
        assertThat(result.initialAdmin()).isNull();
    }

    @Test
    void refreshesTheTokenOnceWhenProvisioningReturnsUnauthorized() throws Exception {
        UUID tenantId = UUID.randomUUID();
        server.createContext("/oauth2/token", exchange -> {
            int count = tokenRequests.incrementAndGet();
            respond(exchange, 200,
                    "{\"access_token\":\"token-" + count + "\",\"expires_in\":300}");
        });
        server.createContext("/api/v1/auth/internal/tenants/" + tenantId + "/provision", exchange -> {
            int count = provisionRequests.incrementAndGet();
            if (count == 1) {
                respond(exchange, 401, "{\"error\":\"invalid_token\"}");
                return;
            }
            lastAuthorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            respond(exchange, 200, "{\"rolesCreated\":0,\"initialAdmin\":null}");
        });

        TenantIdentityProvisioningClient.ProvisionResult result = client().provision(tenantId,
                new TenantIdentityProvisioningClient.ProvisionRequest(List.of(), null));

        assertThat(result.rolesCreated()).isZero();
        assertThat(tokenRequests).hasValue(2);
        assertThat(provisionRequests).hasValue(2);
        assertThat(lastAuthorization).hasValue("Bearer token-2");
    }

    @Test
    void surfacesTheUpstreamStatusForClientErrors() throws Exception {
        UUID tenantId = UUID.randomUUID();
        server.createContext("/oauth2/token", exchange -> respond(exchange, 200,
                "{\"access_token\":\"token\",\"expires_in\":300}"));
        server.createContext("/api/v1/auth/internal/tenants/" + tenantId + "/provision",
                exchange -> respond(exchange, 400, "{\"detail\":\"Unknown tenant role\"}"));

        assertThatThrownBy(() -> client().provision(tenantId,
                new TenantIdentityProvisioningClient.ProvisionRequest(List.of(), null)))
                .isInstanceOf(TenantIdentityProvisioningException.class)
                .hasMessageContaining("status 400")
                .extracting(ex -> ((TenantIdentityProvisioningException) ex).upstreamStatus())
                .isEqualTo(400);
    }

    @Test
    void wrapsTokenAndMalformedResponseFailures() throws Exception {
        UUID tenantId = UUID.randomUUID();
        server.createContext("/oauth2/token", exchange -> respond(exchange, 401, "{}"));
        server.createContext("/api/v1/auth/internal/tenants/" + tenantId + "/provision",
                exchange -> respond(exchange, 200, "{}"));

        assertThatThrownBy(() -> client().provision(tenantId,
                new TenantIdentityProvisioningClient.ProvisionRequest(List.of(), null)))
                .isInstanceOf(TenantIdentityProvisioningException.class)
                .extracting(ex -> ((TenantIdentityProvisioningException) ex).upstreamStatus())
                .isEqualTo(0);
    }

    private AuthServiceTenantIdentityProvisioningClient client() {
        String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
        return new AuthServiceTenantIdentityProvisioningClient(jsonMapper,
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
