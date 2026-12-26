package com.vhgintelligence.auth;

import static org.assertj.core.api.Assertions.assertThat;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.vhgintelligence.auth.support.AuthIntegrationTest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;

class ProtocolEndpointsIntegrationTest extends AuthIntegrationTest {

    private final HttpClient client = HttpClient.newHttpClient();
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void healthIsPublic() throws Exception {
        HttpResponse<String> response = get("/actuator/health");
        assertThat(response.statusCode()).isBetween(200, 299);
        assertThat(response.body()).contains("UP");
    }

    @Test
    void loginPageIsPublic() throws Exception {
        HttpResponse<String> response = get("/login");
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body())
                .contains("<form method=\"post\" action=\"/login\">")
                .contains("name=\"username\"")
                .contains("name=\"password\"")
                .contains("name=\"_csrf\"");
    }

    @Test
    void discoveryAdvertisesIssuerAndEndpoints() throws Exception {
        HttpResponse<String> response = get("/.well-known/openid-configuration");
        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode body = mapper.readTree(response.body());
        assertThat(body.path("issuer").asText()).isEqualTo("http://localhost:8083");
        assertThat(body.path("jwks_uri").asText()).endsWith("/oauth2/jwks");
        assertThat(body.path("authorization_endpoint").asText()).endsWith("/oauth2/authorize");
        assertThat(body.path("token_endpoint").asText()).endsWith("/oauth2/token");
    }

    @Test
    void jwksIsPublicAndExposesTheConfiguredKeyId() throws Exception {
        HttpResponse<String> response = get("/oauth2/jwks");
        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode keys = mapper.readTree(response.body()).path("keys");
        assertThat(keys.isArray()).isTrue();
        assertThat(keys.size()).isGreaterThanOrEqualTo(1);
        assertThat(keys.get(0).path("kid").asText()).isEqualTo("vhg-auth-1");
    }

    @Test
    void authorizeRequiresAuthenticationAndRedirectsToLogin() throws Exception {
        String location = "http://localhost:" + port + "/oauth2/authorize?response_type=code"
                + "&client_id=vhg-ui-test&redirect_uri=http%3A%2F%2Flocalhost%3A4200%2Fcallback"
                + "&scope=openid&state=s&code_challenge=c&code_challenge_method=S256";
        HttpRequest request = HttpRequest.newBuilder(URI.create(location))
                .header("Accept", "text/html")
                .GET().build();
        HttpResponse<Void> response = client.send(request, HttpResponse.BodyHandlers.discarding());
        assertThat(response.statusCode()).isBetween(300, 399);
        assertThat(response.headers().firstValue("Location").orElse("")).contains("/login");
    }

    @Test
    void authorizeRedirectUsesBrowserFacingSchemeAndHostFromGatewayHeaders() throws Exception {
        String location = "http://localhost:" + port + "/oauth2/authorize?response_type=code"
                + "&client_id=vhg-ui-test&redirect_uri=http%3A%2F%2Flocalhost%3A4200%2Fcallback"
                + "&scope=openid&state=s&code_challenge=c&code_challenge_method=S256";
        HttpRequest request = HttpRequest.newBuilder(URI.create(location))
                .header("Accept", "text/html")
                .header("X-Forwarded-Proto", "https")
                .header("X-Forwarded-Host", "app.example.test")
                .GET().build();
        HttpResponse<Void> response = client.send(request, HttpResponse.BodyHandlers.discarding());
        assertThat(response.statusCode()).isBetween(300, 399);
        assertThat(response.headers().firstValue("Location").orElse(""))
                .isEqualTo("https://app.example.test/login");
    }

    @Test
    void tokenEndpointRejectsAnUnknownClient() throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/oauth2/token"))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString("grant_type=authorization_code&code=x"
                        + "&redirect_uri=http%3A%2F%2Flocalhost%3A4200%2Fcallback&client_id=unknown"))
                .build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isBetween(400, 499);
    }

    @Test
    void unconfiguredApiRemainsDenied() throws Exception {
        HttpResponse<String> response = get("/api/v1/auth/me");
        assertThat(response.statusCode()).isBetween(400, 499);
    }

    private HttpResponse<String> get(String path) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }
}
