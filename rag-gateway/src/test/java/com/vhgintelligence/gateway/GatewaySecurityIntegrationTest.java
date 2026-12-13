package com.vhgintelligence.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.nimbusds.jose.jwk.source.ImmutableSecret;
import com.sun.net.httpserver.HttpServer;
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
import org.springframework.boot.test.web.server.LocalServerPort;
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
                "vhg.security.cors.allowed-origins[0]=http://localhost:4200"
        })
class GatewaySecurityIntegrationTest {

    static final String SECRET = "vhg-gateway-test-secret-0123456789";

    /** Records what the gateway actually sent downstream. */
    private static final AtomicReference<String> FORWARDED_PATH = new AtomicReference<>();
    private static final AtomicReference<String> FORWARDED_AUTHORIZATION = new AtomicReference<>();
    private static final AtomicReference<String> FORWARDED_TENANT_HEADER = new AtomicReference<>();

    private static final HttpServer DOWNSTREAM = startDownstream();

    /**
     * The route target comes from {@code ${RAG_SERVICE_URL}}, so setting that property before the
     * context starts redirects the gateway at the stub without touching the route definition
     * (overriding a single indexed property such as {@code routes[0].uri} breaks binding).
     */
    static {
        System.setProperty("RAG_SERVICE_URL", "http://localhost:" + DOWNSTREAM.getAddress().getPort());
    }

    @LocalServerPort
    private int port;

    @AfterAll
    static void stopDownstream() {
        DOWNSTREAM.stop(0);
        System.clearProperty("RAG_SERVICE_URL");
    }

    @BeforeEach
    void resetRecordedRequest() {
        FORWARDED_PATH.set(null);
        FORWARDED_AUTHORIZATION.set(null);
        FORWARDED_TENANT_HEADER.set(null);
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
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .subject("user-1")
                .claim("tenant_id", UUID.randomUUID().toString())
                .issuedAt(Instant.now().minusSeconds(600))
                .expiresAt(expiresAt)
                .build();
        JwtEncoder encoder = new NimbusJwtEncoder(
                new ImmutableSecret<>(SECRET.getBytes(StandardCharsets.UTF_8)));
        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
        return encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
    }
}
