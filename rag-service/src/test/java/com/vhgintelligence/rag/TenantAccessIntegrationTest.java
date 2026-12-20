package com.vhgintelligence.rag;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import com.vhgintelligence.rag.support.PostgresBackedTest;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.web.servlet.MockMvc;

/**
 * End-to-end proof of the Phase 1 contract: no token means no access, a valid token with a
 * {@code tenant_id} claim is accepted, and tenant failures map to the documented status codes.
 */
@SpringBootTest(properties = "vhg.security.jwt.secret=" + TenantAccessIntegrationTest.SECRET)
@AutoConfigureMockMvc
class TenantAccessIntegrationTest extends PostgresBackedTest {

    static final String SECRET = "vhg-integration-test-secret-0123456789";

    @Autowired
    private MockMvc mockMvc;

    @Test
    void rejectsRequestsWithoutAToken() throws Exception {
        mockMvc.perform(post("/api/v1/chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"hello\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void acceptsAValidTokenWithATenantClaim() throws Exception {
        UUID tenant = registerTenant();
        String token = token(tenant.toString(), Instant.now().plusSeconds(300));

        mockMvc.perform(get("/api/v1/documents")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(content().json("[]"));
    }

    @Test
    void rejectsATokenWithoutTenantClaim() throws Exception {
        String token = token(null, Instant.now().plusSeconds(300));

        mockMvc.perform(post("/api/v1/chat")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"hello\"}"))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value(
                        org.hamcrest.Matchers.containsString("missing-tenant-claim")));
    }

    @Test
    void rejectsAMalformedTenantClaim() throws Exception {
        String token = token("not-a-uuid", Instant.now().plusSeconds(300));

        mockMvc.perform(post("/api/v1/chat")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"hello\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value(
                        org.hamcrest.Matchers.containsString("invalid-tenant-id")));
    }

    @Test
    void rejectsAnExpiredToken() throws Exception {
        String token = token(UUID.randomUUID().toString(), Instant.now().minusSeconds(60));

        mockMvc.perform(post("/api/v1/chat")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"hello\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void ignoresAClientSuppliedTenantHeader() throws Exception {
        UUID tenant = registerTenant();
        String token = token(tenant.toString(), Instant.now().plusSeconds(300));

        // A spoofed header must not change the outcome: the claim is the only source of truth.
        mockMvc.perform(get("/api/v1/documents")
                        .header("Authorization", "Bearer " + token)
                        .header("X-Tenant-Id", UUID.randomUUID().toString()))
                .andExpect(status().isOk());
    }

    @Test
    void rejectsAnUnregisteredTenant() throws Exception {
        String token = token(UUID.randomUUID().toString(), Instant.now().plusSeconds(300));

        mockMvc.perform(get("/api/v1/documents")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.type").value(
                        org.hamcrest.Matchers.containsString("unknown-tenant")));
    }

    @Test
    void rejectsASuspendedTenant() throws Exception {
        UUID tenant = registerTenant();
        jdbcTemplate.update("update tenants set status = 'SUSPENDED' where id = ?", tenant);
        String token = token(tenant.toString(), Instant.now().plusSeconds(300));

        mockMvc.perform(get("/api/v1/documents")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.type").value(
                        org.hamcrest.Matchers.containsString("tenant-not-active")));
    }

    private static String token(String tenantClaim, Instant expiresAt) {
        JwtClaimsSet.Builder claims = JwtClaimsSet.builder()
                .issuer("https://issuer.test")
                .audience(java.util.List.of("vhg-intelligence-api"))
                .subject("user-1")
                .issuedAt(Instant.now().minusSeconds(600))
                .expiresAt(expiresAt);
        if (tenantClaim != null) {
            claims.claim("tenant_id", tenantClaim);
        }
        JwtEncoder encoder = new NimbusJwtEncoder(
                new ImmutableSecret<>(SECRET.getBytes(StandardCharsets.UTF_8)));
        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
        return encoder.encode(JwtEncoderParameters.from(header, claims.build())).getTokenValue();
    }
}
