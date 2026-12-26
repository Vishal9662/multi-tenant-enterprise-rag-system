package com.vhgintelligence.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.nimbusds.jose.jwk.source.ImmutableSecret;
import com.sun.net.httpserver.HttpServer;
import com.vhgintelligence.gateway.bff.AdminAwareOidcUserService;
import com.vhgintelligence.gateway.web.RequestLoggingFilter;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.ResolvableType;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserRequest;
import org.springframework.security.oauth2.client.userinfo.ReactiveOAuth2UserService;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.http.HttpHeaders;
import org.springframework.web.server.session.DefaultWebSessionManager;
import org.springframework.web.server.session.InMemoryWebSessionStore;
import org.springframework.web.server.session.WebSessionIdResolver;
import org.springframework.web.server.session.WebSessionManager;
import org.springframework.http.HttpStatusCode;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * Proves the edge is closed and that an accepted request is forwarded correctly.
 *
 * <p>The downstream is a stub HTTP server started by this test, not a real service. An earlier
 * version pointed at {@code localhost:8081} and asserted "2xx or 5xx", which silently depended on
 * whether a developer happened to be running the API: with one up, the stub's own 401 made the
 * test fail for reasons unrelated to the gateway. A stub removes that coupling and lets the test
 * assert what actually matters — the rewritten path and the forwarded credentials.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "vhg.security.jwt.secret=" + GatewaySecurityIntegrationTest.SECRET,
                "vhg.security.jwt.issuer=https://issuer.test",
                "vhg.security.jwt.audience=vhg-intelligence-api",
                "vhg.bff.issuer=https://issuer.test",
                "vhg.bff.client-id=gateway-test-client",
                "vhg.bff.client-secret=gateway-test-secret",
                "vhg.bff.redirect-uri=http://localhost:8080/login/oauth2/code/vhg",
                "vhg.bff.secure-cookie=false",
                "spring.autoconfigure.exclude=org.springframework.boot.session.autoconfigure.SessionAutoConfiguration,org.springframework.boot.session.data.redis.autoconfigure.SessionDataRedisAutoConfiguration",
                "management.health.redis.enabled=false",
                "vhg.security.cors.allowed-origins[0]=http://localhost:4200"
        })
@Import(GatewaySecurityIntegrationTest.InMemorySessionTestConfig.class)
class GatewaySecurityIntegrationTest {

    static final String SECRET = "vhg-gateway-test-secret-0123456789";

    /** Records what the gateway actually sent downstream. */
    private static final AtomicReference<String> FORWARDED_PATH = new AtomicReference<>();
    private static final AtomicReference<String> FORWARDED_AUTHORIZATION = new AtomicReference<>();
    private static final AtomicReference<String> FORWARDED_TENANT_HEADER = new AtomicReference<>();
    private static final AtomicReference<String> FORWARDED_HOST = new AtomicReference<>();
    private static final AtomicReference<String> FORWARDED_X_FORWARDED_HOST = new AtomicReference<>();
    private static final AtomicReference<String> FORWARDED_X_FORWARDED_PROTO = new AtomicReference<>();
    private static final AtomicReference<String> FORWARDED_FORWARDED = new AtomicReference<>();

    private static final HttpServer DOWNSTREAM = startDownstream();

    /**
     * The route target comes from {@code ${RAG_SERVICE_URL}}, so setting that property before the
     * context starts redirects the gateway at the stub without touching the route definition
     * (overriding a single indexed property such as {@code routes[0].uri} breaks binding).
     */
    static {
        String stub = "http://localhost:" + DOWNSTREAM.getAddress().getPort();
        System.setProperty("RAG_SERVICE_URL", stub);
        System.setProperty("AUTH_SERVICE_URL", stub);
    }

    @LocalServerPort
    private int port;

    @org.springframework.beans.factory.annotation.Autowired
    private ApplicationContext context;

    @AfterAll
    static void stopDownstream() {
        DOWNSTREAM.stop(0);
        System.clearProperty("RAG_SERVICE_URL");
        System.clearProperty("AUTH_SERVICE_URL");
    }

    @BeforeEach
    void resetRecordedRequest() {
        FORWARDED_PATH.set(null);
        FORWARDED_AUTHORIZATION.set(null);
        FORWARDED_TENANT_HEADER.set(null);
        FORWARDED_HOST.set(null);
        FORWARDED_X_FORWARDED_HOST.set(null);
        FORWARDED_X_FORWARDED_PROTO.set(null);
        FORWARDED_FORWARDED.set(null);
    }

    @Test
    void healthProbeIsPublic() {
        client().get().uri("/actuator/health")
                .exchange()
                .expectStatus().isOk();
    }

    @Test
    void rejectsRequestsWithoutAToken() {
        client().get().uri("/api/v1/rag/chat")
                .exchange()
                .expectStatus().isUnauthorized();

        assertThat(FORWARDED_PATH.get())
                .as("an unauthenticated request must never reach the downstream")
                .isNull();
    }

    @Test
    void allowsOidcDiscoveryWithoutToken() {
        HttpStatusCode status = client().get().uri("/.well-known/openid-configuration")
                .exchange()
                .returnResult(String.class)
                .getStatus();
        assertThat(status.is2xxSuccessful()).isTrue();
        assertThat(FORWARDED_PATH.get()).isEqualTo("/.well-known/openid-configuration");
    }

    @Test
    void startsBffLoginWithAnOpaqueSecureCookieSession() {
        var response = client().get().uri("/oauth2/authorization/vhg")
                .exchange()
                .returnResult(String.class);

        assertThat(response.getStatus().is3xxRedirection()).isTrue();
        assertThat(response.getResponseHeaders().getLocation().toString())
                .contains("https://issuer.test/oauth2/authorize")
                .contains("redirect_uri=http://localhost:8080/login/oauth2/code/vhg")
                .contains("code_challenge_method=S256");
        assertThat(response.getResponseHeaders().get(HttpHeaders.SET_COOKIE))
                .anySatisfy(cookie -> assertThat(cookie)
                        .contains("VHGSESSION=")
                        .contains("HTTPOnly")
                        .contains("SameSite=Lax")
                        .contains("Path=/"));
        assertThat(FORWARDED_PATH.get())
                .as("the BFF login endpoint must be handled by the gateway, not proxied to auth-service")
                .isNull();
    }

    @Test
    void forwardsOauthProtocolEndpointsWithoutToken() {
        for (String path : List.of(
                "/oauth2/authorize",
                "/oauth2/token",
                "/oauth2/jwks",
                "/oauth2/revoke",
                "/oauth2/introspect",
                "/oauth2/device_authorization",
                "/oauth2/device_verification")) {
            HttpStatusCode status = client().get().uri(path)
                    .exchange()
                    .returnResult(String.class)
                    .getStatus();
            assertThat(status.is2xxSuccessful()).as(path).isTrue();
            assertThat(FORWARDED_PATH.get()).as(path).isEqualTo(path);
        }
    }

    @Test
    void csrfBootstrapIssuesAngularReadableCookieAndLogoutRejectsMissingCsrf() {
        var csrfResponse = client().get().uri("/bff/csrf")
                .exchange()
                .returnResult(String.class);
        assertThat(csrfResponse.getStatus().value()).isEqualTo(204);
        assertThat(csrfResponse.getResponseHeaders().get(HttpHeaders.SET_COOKIE))
                .anySatisfy(cookie -> assertThat(cookie)
                        .contains("XSRF-TOKEN=")
                        .doesNotContain("HttpOnly")
                        .contains("SameSite=Lax"));

        client().post().uri("/bff/logout")
                .exchange()
                .expectStatus().isForbidden();
    }

    @Test
    void unimplementedAuthRoutesAreNotPublic() {
        for (String path : List.of("/api/v1/auth/register", "/api/v1/auth/forgot-password",
                "/api/v1/auth/reset-password", "/api/v1/auth/logout")) {
            client().get().uri(path)
                    .exchange()
                    .expectStatus().isUnauthorized();
        }
        assertThat(FORWARDED_PATH.get())
                .as("unauthenticated phantom routes must never reach auth-service")
                .isNull();
    }

    @Test
    void oauth2LoginPicksUpTheAdminRoleAwareOidcUserService() {
        ResolvableType type = ResolvableType.forClassWithGenerics(
                ReactiveOAuth2UserService.class, OidcUserRequest.class, OidcUser.class);
        assertThat(context.getBeanProvider(type).getIfAvailable())
                .isInstanceOf(AdminAwareOidcUserService.class);
    }

    @Test
    void adminPathsRequireThePlatformAdminRoleAtTheEdge() {
        client().get().uri("/api/v1/admin/tenants")
                .header("Authorization", "Bearer " + token(Instant.now().plusSeconds(300)))
                .exchange()
                .expectStatus().isForbidden();
        client().get().uri("/api/v1/admin/tenants")
                .header("Authorization", "Bearer " + tokenWithRoles(Instant.now().plusSeconds(300),
                        List.of("tenant-admin")))
                .exchange()
                .expectStatus().isForbidden();
        assertThat(FORWARDED_PATH.get())
                .as("non-admin tokens must be rejected before the admin route is reached")
                .isNull();

        HttpStatusCode status = client().get().uri("/api/v1/admin/tenants")
                .header("Authorization", "Bearer " + tokenWithRoles(Instant.now().plusSeconds(300),
                        List.of("vhg-platform-admin")))
                .exchange()
                .returnResult(String.class)
                .getStatus();
        assertThat(status.is2xxSuccessful()).isTrue();
        assertThat(FORWARDED_PATH.get()).isEqualTo("/api/v1/admin/tenants");
    }

    @Test
    void forwardsAuthApiWithToken() {
        HttpStatusCode status = client().get().uri("/api/v1/auth/me")
                .header("Authorization", "Bearer " + token(Instant.now().plusSeconds(300)))
                .exchange()
                .returnResult(String.class)
                .getStatus();
        assertThat(status.is2xxSuccessful()).isTrue();
        assertThat(FORWARDED_PATH.get()).isEqualTo("/api/v1/auth/me");
    }

    @Test
    void rejectsAnExpiredToken() {
        client().get().uri("/api/v1/rag/chat")
                .header("Authorization", "Bearer " + token(Instant.now().minusSeconds(60)))
                .exchange()
                .expectStatus().isUnauthorized();
    }

    @Test
    void logsRejectedRequestsAtTheEdge() {
        Logger logger = (Logger) LoggerFactory.getLogger(RequestLoggingFilter.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            client().get().uri("/api/v1/rag/chat")
                    .exchange()
                    .expectStatus().isUnauthorized();

            ILoggingEvent rejection = awaitLineFor(appender, "GET /api/v1/rag/chat");
            assertThat(rejection.getLevel())
                    .as("a rejected request is a client error at the edge")
                    .isEqualTo(Level.WARN);
            assertThat(rejection.getFormattedMessage())
                    .as("the line must identify the rejection and that no route was reached")
                    .contains("route=-")
                    .contains("-> 401");
        } finally {
            logger.detachAppender(appender);
        }
    }

    private static ILoggingEvent awaitLineFor(ListAppender<ILoggingEvent> appender, String path) {
        long deadline = System.nanoTime() + java.time.Duration.ofSeconds(2).toNanos();
        while (System.nanoTime() < deadline) {
            List<ILoggingEvent> events = List.copyOf(appender.list);
            for (ILoggingEvent event : events) {
                if (event.getFormattedMessage().contains(path)) {
                    return event;
                }
            }
            try {
                Thread.sleep(25);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted while waiting for a log line", ex);
            }
        }
        throw new AssertionError("No log line for " + path + " within 2 seconds");
    }

    @Test
    void bearerWriteDoesNotRequireCsrfAndIsForwarded() {
        HttpStatusCode status = client().post().uri("/api/v1/rag/documents")
                .header("Authorization", "Bearer " + token(Instant.now().plusSeconds(300)))
                .exchange()
                .returnResult(String.class)
                .getStatus();

        assertThat(status.is2xxSuccessful()).isTrue();
        assertThat(FORWARDED_PATH.get()).isEqualTo("/api/v1/documents");
        assertThat(FORWARDED_AUTHORIZATION.get()).startsWith("Bearer ");
    }

    @Test
    void forwardsAValidTokenDownstream() {
        HttpStatusCode status = client().get().uri("/api/v1/rag/chat")
                .header("Authorization", "Bearer " + token(Instant.now().plusSeconds(300)))
                .exchange()
                .returnResult(String.class)
                .getStatus();

        assertThat(status.is2xxSuccessful())
                .as("the stub downstream answers 200, so a non-2xx means the edge broke the call")
                .isTrue();
        assertThat(FORWARDED_PATH.get())
                .as("/api/v1/rag/** must be rewritten to the API's /api/v1/** surface")
                .isEqualTo("/api/v1/chat");
        assertThat(FORWARDED_AUTHORIZATION.get())
                .as("the token must be forwarded so the API can re-validate it (ADR-0002)")
                .startsWith("Bearer ");
    }

    @Test
    void allowsBrowserPreflightForConfiguredOrigin() {
        client().options().uri("/api/v1/rag/documents")
                .header("Origin", "http://localhost:4200")
                .header("Access-Control-Request-Method", "POST")
                .header("Access-Control-Request-Headers", "authorization,content-type")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().valueEquals("Access-Control-Allow-Origin", "http://localhost:4200")
                .expectHeader().valueEquals("Access-Control-Allow-Methods", "GET,POST,PUT,PATCH,DELETE,OPTIONS");
    }

    @Test
    void stripsAClientSuppliedTenantHeader() {
        client().get().uri("/api/v1/rag/chat")
                .header("Authorization", "Bearer " + token(Instant.now().plusSeconds(300)))
                .header("X-Tenant-Id", "00000000-0000-0000-0000-000000000000")
                .exchange()
                .expectStatus().isOk();

        assertThat(FORWARDED_TENANT_HEADER.get())
                .as("tenant identity comes from the token only, never from a client header")
                .isNull();
    }

    @Test
    void preservesThePublicHostAndOverwritesUntrustedForwardedHeaders() {
        HttpStatusCode status = client().get().uri("/.well-known/openid-configuration")
                .header("X-Forwarded-Host", "attacker.example")
                .header("X-Forwarded-Proto", "https")
                .header("Forwarded", "proto=https;host=attacker.example")
                .exchange()
                .returnResult(String.class)
                .getStatus();

        assertThat(status.is2xxSuccessful()).isTrue();
        assertThat(FORWARDED_HOST.get())
                .as("auth-service must see the browser-facing gateway host, not the internal upstream host")
                .isEqualTo("localhost:" + port);
        assertThat(FORWARDED_X_FORWARDED_HOST.get()).isEqualTo("localhost:" + port);
        assertThat(FORWARDED_X_FORWARDED_PROTO.get()).isEqualTo("http");
        assertThat(FORWARDED_FORWARDED.get())
                .as("client-supplied standard Forwarded header must not reach the downstream service")
                .isNull();
    }

    private WebTestClient client() {
        return WebTestClient.bindToServer().baseUrl("http://localhost:" + port).build();
    }

    private static HttpServer startDownstream() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/", exchange -> {
                FORWARDED_PATH.set(exchange.getRequestURI().getRawPath());
                FORWARDED_AUTHORIZATION.set(exchange.getRequestHeaders().getFirst("Authorization"));
                FORWARDED_TENANT_HEADER.set(exchange.getRequestHeaders().getFirst("X-Tenant-Id"));
                FORWARDED_HOST.set(exchange.getRequestHeaders().getFirst("Host"));
                FORWARDED_X_FORWARDED_HOST.set(exchange.getRequestHeaders().getFirst("X-Forwarded-Host"));
                FORWARDED_X_FORWARDED_PROTO.set(exchange.getRequestHeaders().getFirst("X-Forwarded-Proto"));
                FORWARDED_FORWARDED.set(exchange.getRequestHeaders().getFirst("Forwarded"));

                byte[] body = "stub".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, body.length);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(body);
                }
            });
            server.start();
            return server;
        } catch (IOException ex) {
            throw new IllegalStateException("Could not start the stub downstream server", ex);
        }
    }

    private static String token(Instant expiresAt) {
        return tokenWithRoles(expiresAt, List.of());
    }

    private static String tokenWithRoles(Instant expiresAt, List<String> roles) {
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer("https://issuer.test")
                .audience(java.util.List.of("vhg-intelligence-api"))
                .subject("user-1")
                .claim("tenant_id", UUID.randomUUID().toString())
                .claim("roles", roles)
                .issuedAt(Instant.now().minusSeconds(600))
                .expiresAt(expiresAt)
                .build();
        JwtEncoder encoder = new NimbusJwtEncoder(
                new ImmutableSecret<>(SECRET.getBytes(StandardCharsets.UTF_8)));
        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
        return encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class InMemorySessionTestConfig {
        @Bean
        WebSessionManager webSessionManager(WebSessionIdResolver sessionIdResolver) {
            DefaultWebSessionManager manager = new DefaultWebSessionManager();
            manager.setSessionStore(new InMemoryWebSessionStore());
            manager.setSessionIdResolver(sessionIdResolver);
            return manager;
        }
    }
}
