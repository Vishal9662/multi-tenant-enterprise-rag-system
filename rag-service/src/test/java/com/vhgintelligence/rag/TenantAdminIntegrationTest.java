package com.vhgintelligence.rag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import com.vhgintelligence.rag.persistence.TenantJdbcExecutor;
import com.vhgintelligence.rag.support.PostgresBackedTest;
import com.vhgintelligence.rag.tenant.TenantId;
import com.vhgintelligence.rag.tenant.TenantOffboardingJob;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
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

@SpringBootTest(properties = {
        "vhg.security.jwt.secret=" + TenantAdminIntegrationTest.SECRET,
        // Keep the scheduler out of the assertions: tests invoke the job explicitly.
        "vhg.tenant.offboarding.poll-delay=3600000"})
@AutoConfigureMockMvc
class TenantAdminIntegrationTest extends PostgresBackedTest {

    static final String SECRET = "vhg-admin-integration-test-secret-0123456789";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TenantJdbcExecutor tenantJdbcExecutor;

    @Autowired
    private TenantOffboardingJob tenantOffboardingJob;

    @Test
    void requiresThePlatformAdminRole() throws Exception {
        String token = token(null, List.of("tenant-user"));

        mockMvc.perform(get("/api/v1/admin/tenants")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    @Test
    void createsListsSuspendsAndRestoresATenant() throws Exception {
        UUID tenantId = UUID.randomUUID();
        String slug = "acme-" + UUID.randomUUID().toString().substring(0, 8);
        String admin = token(null, List.of("vhg-platform-admin"));

        mockMvc.perform(post("/api/v1/admin/tenants")
                        .header("Authorization", "Bearer " + admin)
                        .header("X-Correlation-Id", "create-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createBody(tenantId, slug)))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "/api/v1/admin/tenants/" + tenantId))
                .andExpect(jsonPath("$.id").value(tenantId.toString()))
                .andExpect(jsonPath("$.slug").value(slug))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.version").value(0));

        mockMvc.perform(get("/api/v1/admin/tenants")
                        .header("Authorization", "Bearer " + admin))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString(tenantId.toString())));

        mockMvc.perform(get("/api/v1/admin/tenants/" + tenantId + "/audit")
                        .header("Authorization", "Bearer " + admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].action").value("CREATE"))
                .andExpect(jsonPath("$[0].correlationId").value("create-1"));

        String tenantToken = token(tenantId.toString(), List.of("tenant-user"));
        mockMvc.perform(get("/api/v1/documents")
                        .header("Authorization", "Bearer " + tenantToken))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/admin/tenants/" + tenantId + "/suspend")
                        .header("Authorization", "Bearer " + admin)
                        .header("X-Correlation-Id", "suspend-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(statusBody(0, "billing hold")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUSPENDED"))
                .andExpect(jsonPath("$.version").value(1));

        mockMvc.perform(get("/api/v1/documents")
                        .header("Authorization", "Bearer " + tenantToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.type").value(
                        org.hamcrest.Matchers.containsString("tenant-not-active")));

        mockMvc.perform(post("/api/v1/admin/tenants/" + tenantId + "/restore")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(statusBody(1, "billing resolved")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.version").value(2));

        mockMvc.perform(get("/api/v1/documents")
                        .header("Authorization", "Bearer " + tenantToken))
                .andExpect(status().isOk());
    }

    @Test
    void treatsASameIdCreateAsAnIdempotentRetry() throws Exception {
        UUID tenantId = UUID.randomUUID();
        String slug = "retry-" + UUID.randomUUID().toString().substring(0, 8);
        String admin = token(null, List.of("vhg-platform-admin"));
        String body = createBody(tenantId, slug);

        mockMvc.perform(post("/api/v1/admin/tenants")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/api/v1/admin/tenants")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(tenantId.toString()));

        Integer count = jdbcTemplate.queryForObject(
                "select count(*) from tenant_audit_events where tenant_id = ? and action = 'CREATE'",
                Integer.class, tenantId);
        org.assertj.core.api.Assertions.assertThat(count).isEqualTo(1);
    }

    @Test
    void rejectsAStaleLifecycleVersion() throws Exception {
        UUID tenantId = UUID.randomUUID();
        String slug = "stale-" + UUID.randomUUID().toString().substring(0, 8);
        String admin = token(null, List.of("vhg-platform-admin"));

        mockMvc.perform(post("/api/v1/admin/tenants")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createBody(tenantId, slug)))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/api/v1/admin/tenants/" + tenantId + "/suspend")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(statusBody(99, "stale console")))
                .andExpect(status().isConflict());
    }

    @Test
    void rejectsOffboardingWithTheWrongSlugConfirmation() throws Exception {
        UUID tenantId = UUID.randomUUID();
        String slug = "confirm-" + UUID.randomUUID().toString().substring(0, 8);
        String admin = token(null, List.of("vhg-platform-admin"));
        createTenant(admin, tenantId, slug);

        mockMvc.perform(post("/api/v1/admin/tenants/" + tenantId + "/offboard")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(offboardBody(0, "not-the-slug", "mistyped")))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get("/api/v1/admin/tenants/" + tenantId)
                        .header("Authorization", "Bearer " + admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"));
    }

    @Test
    void offboardsATenantPurgesItsDataAndRetainsAudit() throws Exception {
        UUID tenantId = UUID.randomUUID();
        String slug = "offboard-" + UUID.randomUUID().toString().substring(0, 8);
        String admin = token(null, List.of("vhg-platform-admin"));
        createTenant(admin, tenantId, slug);

        UUID documentId = UUID.randomUUID();
        tenantJdbcExecutor.execute(TenantId.of(tenantId), jdbc -> {
            jdbc.update("""
                    insert into documents (id, tenant_id, filename, content_type, size_bytes, status)
                    values (?, ?, 'policy.txt', 'text/plain', 11, 'READY')
                    """, documentId, tenantId);
            jdbc.update("""
                    insert into chunks (id, tenant_id, document_id, chunk_index, content)
                    values (?, ?, ?, 0, 'policy text')
                    """, UUID.randomUUID(), tenantId, documentId);
            jdbc.update("""
                    insert into outbox_events (id, tenant_id, document_id, event_type, payload)
                    values (?, ?, ?, 'DOCUMENT_STORED', '{}'::jsonb)
                    """, UUID.randomUUID(), tenantId, documentId);
            return null;
        });

        mockMvc.perform(post("/api/v1/admin/tenants/" + tenantId + "/offboard")
                        .header("Authorization", "Bearer " + admin)
                        .header("X-Correlation-Id", "offboard-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(offboardBody(0, slug, "contract ended")))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("SUSPENDED"))
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.offboardingRequestedAt").exists());

        String tenantToken = token(tenantId.toString(), List.of("tenant-user"));
        mockMvc.perform(get("/api/v1/documents")
                        .header("Authorization", "Bearer " + tenantToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.type").value(
                        org.hamcrest.Matchers.containsString("tenant-not-active")));

        mockMvc.perform(post("/api/v1/admin/tenants/" + tenantId + "/restore")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(statusBody(1, "undo")))
                .andExpect(status().isConflict());

        // Repeat request is idempotent: current state is returned without a second audit event.
        mockMvc.perform(post("/api/v1/admin/tenants/" + tenantId + "/offboard")
                        .header("Authorization", "Bearer " + admin)
                        .header("X-Correlation-Id", "offboard-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(offboardBody(0, slug, "contract ended")))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("SUSPENDED"));
        assertThat(auditCount(tenantId, "OFFBOARD_REQUEST")).isEqualTo(1);

        tenantOffboardingJob.purgeDueTenants();

        mockMvc.perform(get("/api/v1/admin/tenants/" + tenantId)
                        .header("Authorization", "Bearer " + admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DELETED"))
                .andExpect(jsonPath("$.deletedAt").exists());

        assertThat(tenantScopedCount(tenantId, "documents")).isZero();
        assertThat(tenantScopedCount(tenantId, "chunks")).isZero();
        assertThat(tenantScopedCount(tenantId, "outbox_events")).isZero();
        assertThat(auditCount(tenantId, "OFFBOARD_COMPLETE")).isEqualTo(1);

        mockMvc.perform(get("/api/v1/documents")
                        .header("Authorization", "Bearer " + tenantToken))
                .andExpect(status().isForbidden());

        // A second run must not duplicate the completion audit or change the deleted tenant.
        tenantOffboardingJob.purgeDueTenants();
        assertThat(auditCount(tenantId, "OFFBOARD_COMPLETE")).isEqualTo(1);
        mockMvc.perform(get("/api/v1/admin/tenants/" + tenantId)
                        .header("Authorization", "Bearer " + admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DELETED"))
                .andExpect(jsonPath("$.version").value(2));
    }

    private void createTenant(String admin, UUID tenantId, String slug) throws Exception {
        mockMvc.perform(post("/api/v1/admin/tenants")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createBody(tenantId, slug)))
                .andExpect(status().isCreated());
    }

    private int auditCount(UUID tenantId, String action) {
        Integer count = jdbcTemplate.queryForObject(
                "select count(*) from tenant_audit_events where tenant_id = ? and action = ?",
                Integer.class, tenantId, action);
        return count == null ? 0 : count;
    }

    private int tenantScopedCount(UUID tenantId, String table) {
        Integer count = tenantJdbcExecutor.execute(TenantId.of(tenantId), jdbc ->
                jdbc.queryForObject("select count(*) from " + table + " where tenant_id = ?",
                        Integer.class, tenantId));
        return count == null ? 0 : count;
    }

    private static String offboardBody(int expectedVersion, String confirmSlug, String reason) {
        return """
                {"expectedVersion":%d,"confirmSlug":"%s","reason":"%s"}
                """.formatted(expectedVersion, confirmSlug, reason);
    }

    private static String createBody(UUID tenantId, String slug) {
        return """
                {"tenantId":"%s","name":"Acme Corporation","slug":"%s","externalId":"idp-%s"}
                """.formatted(tenantId, slug, tenantId);
    }

    private static String statusBody(int expectedVersion, String reason) {
        return """
                {"expectedVersion":%d,"reason":"%s"}
                """.formatted(expectedVersion, reason);
    }

    private static String token(String tenantClaim, List<String> roles) {
        JwtClaimsSet.Builder claims = JwtClaimsSet.builder()
                .issuer("https://issuer.test")
                .audience(java.util.List.of("vhg-intelligence-api"))
                .subject("admin-1")
                .issuedAt(Instant.now().minusSeconds(60))
                .expiresAt(Instant.now().plusSeconds(300))
                .claim("roles", roles);
        if (tenantClaim != null) {
            claims.claim("tenant_id", tenantClaim);
        }
        JwtEncoder encoder = new NimbusJwtEncoder(
                new ImmutableSecret<>(SECRET.getBytes(StandardCharsets.UTF_8)));
        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
        return encoder.encode(JwtEncoderParameters.from(header, claims.build())).getTokenValue();
    }
}
