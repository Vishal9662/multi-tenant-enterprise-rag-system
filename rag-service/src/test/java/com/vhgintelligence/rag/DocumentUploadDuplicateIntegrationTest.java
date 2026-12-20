package com.vhgintelligence.rag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doNothing;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import com.vhgintelligence.rag.persistence.TenantJdbcExecutor;
import com.vhgintelligence.rag.storage.DocumentObjectStore;
import com.vhgintelligence.rag.support.PostgresBackedTest;
import com.vhgintelligence.rag.tenant.TenantId;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties = "vhg.security.jwt.secret=" + DocumentUploadDuplicateIntegrationTest.SECRET)
@AutoConfigureMockMvc
class DocumentUploadDuplicateIntegrationTest extends PostgresBackedTest {

    static final String SECRET = "vhg-upload-duplicate-test-secret-0123456789";
    private static final String ROLE = "EMPLOYEE";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TenantJdbcExecutor tenantJdbcExecutor;

    @MockitoBean
    private DocumentObjectStore objectStore;

    @BeforeEach
    void allowObjectStore() {
        doNothing().when(objectStore).put(anyString(), any(), anyLong(), anyString());
    }

    @Test
    void rejectsDuplicateActiveUploadButAllowsRetryAfterFailure() throws Exception {
        UUID tenantId = registerTenant("upload-" + UUID.randomUUID());
        provisionMember(tenantId, ROLE);
        String token = token(tenantId.toString());
        MockMultipartFile file = new MockMultipartFile("file", "policy.txt",
                MediaType.TEXT_PLAIN_VALUE, "same content".getBytes(StandardCharsets.UTF_8));

        String firstBody = mockMvc.perform(multipart("/api/v1/documents").file(file).param("audienceRoles", ROLE)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("STORED"))
                .andReturn().getResponse().getContentAsString();
        String documentId = com.jayway.jsonpath.JsonPath.read(firstBody, "$.documentId");

        mockMvc.perform(multipart("/api/v1/documents").file(file).param("audienceRoles", ROLE)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DUPLICATE_UPLOAD"))
                .andExpect(jsonPath("$.existingDocumentId").value(documentId))
                .andExpect(jsonPath("$.existingStatus").value("STORED"));

        // Failed rows are excluded from the duplicate guard so a real failure can be retried.
        tenantJdbcExecutor.execute(TenantId.of(tenantId), jdbc -> {
            jdbc.update("update documents set status = 'FAILED', failure_reason = 'test' where id = ?::uuid",
                    documentId);
            return null;
        });

        mockMvc.perform(multipart("/api/v1/documents").file(file).param("audienceRoles", ROLE)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("STORED"));

        Integer activeCount = tenantJdbcExecutor.execute(TenantId.of(tenantId), jdbc ->
                jdbc.queryForObject("""
                        select count(*) from documents
                         where tenant_id = ? and content_sha256 is not null and status <> 'DELETED'
                        """, Integer.class, tenantId));
        assertThat(activeCount).isEqualTo(2); // FAILED + STORED
    }

    @Test
    void allowsSameContentForDifferentTenants() throws Exception {
        UUID tenantA = registerTenant("tenant-a-" + UUID.randomUUID());
        UUID tenantB = registerTenant("tenant-b-" + UUID.randomUUID());
        provisionMember(tenantA, ROLE);
        provisionMember(tenantB, ROLE);
        MockMultipartFile file = new MockMultipartFile("file", "policy.txt",
                MediaType.TEXT_PLAIN_VALUE, "same content".getBytes(StandardCharsets.UTF_8));

        mockMvc.perform(multipart("/api/v1/documents").file(file).param("audienceRoles", ROLE)
                        .header("Authorization", "Bearer " + token(tenantA.toString())))
                .andExpect(status().isAccepted());
        mockMvc.perform(multipart("/api/v1/documents").file(file).param("audienceRoles", ROLE)
                        .header("Authorization", "Bearer " + token(tenantB.toString())))
                .andExpect(status().isAccepted());
    }

    @Test
    void deniesDocumentAccessWhenUserLacksAudienceRole() throws Exception {
        UUID tenantId = registerTenant("acl-" + UUID.randomUUID());
        provisionMember(tenantId, "EMPLOYEE", "user-1");
        provisionMember(tenantId, "MANAGER", "user-2");
        MockMultipartFile file = new MockMultipartFile("file", "policy.txt",
                MediaType.TEXT_PLAIN_VALUE, "secret content".getBytes(StandardCharsets.UTF_8));

        String body = mockMvc.perform(multipart("/api/v1/documents").file(file).param("audienceRoles", "EMPLOYEE")
                        .header("Authorization", "Bearer " + token(tenantId.toString(), "user-1")))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        String documentId = com.jayway.jsonpath.JsonPath.read(body, "$.documentId");

        mockMvc.perform(get("/api/v1/documents").header("Authorization", "Bearer " + token(tenantId.toString(), "user-2")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));

        mockMvc.perform(get("/api/v1/documents/" + documentId).header("Authorization", "Bearer " + token(tenantId.toString(), "user-2")))
                .andExpect(status().isNotFound());

        mockMvc.perform(get("/api/v1/documents/" + documentId).header("Authorization", "Bearer " + token(tenantId.toString(), "user-1")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.documentId").value(documentId));
    }

    private void provisionMember(UUID tenantId, String roleName) {
        provisionMember(tenantId, roleName, "user-1");
    }

    private void provisionMember(UUID tenantId, String roleName, String subject) {
        tenantJdbcExecutor.execute(TenantId.of(tenantId), jdbc -> {
            UUID roleId = jdbc.query("select id from tenant_roles where tenant_id = ? and name = ?", (rs, rn) -> UUID.fromString(rs.getString("id")), tenantId, roleName)
                    .stream().findFirst().orElseGet(() -> {
                        UUID id = UUID.randomUUID();
                        jdbc.update("insert into tenant_roles (id, tenant_id, name, description, created_at, updated_at) values (?,?,?,?, now(), now())",
                                id, tenantId, roleName, "test");
                        return id;
                    });
            UUID memberId = jdbc.query("select id from tenant_members where tenant_id = ? and issuer = ? and subject = ?",
                    (rs, rn) -> UUID.fromString(rs.getString("id")), tenantId, "https://issuer.test", subject)
                    .stream().findFirst().orElseGet(() -> {
                        UUID id = UUID.randomUUID();
                        jdbc.update("insert into tenant_members (id, tenant_id, issuer, subject, email, display_name, status, created_at, updated_at, created_by, updated_by) values (?,?,?,?,?,?, 'ACTIVE', now(), now(), 'test','test')",
                                id, tenantId, "https://issuer.test", subject, subject + "@test.local", subject);
                        return id;
                    });
            int exists = jdbc.queryForObject("select count(*) from tenant_member_roles where tenant_id=? and member_id=? and role_id=?", Integer.class, tenantId, memberId, roleId);
            if (exists == 0) {
                jdbc.update("insert into tenant_member_roles (tenant_id, member_id, role_id, created_at, created_by) values (?,?,?, now(), 'test')",
                        tenantId, memberId, roleId);
            }
            return null;
        });
    }

    private static String token(String tenantClaim) {
        return token(tenantClaim, "user-1");
    }

    private static String token(String tenantClaim, String subject) {
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer("https://issuer.test")
                .audience(List.of("vhg-intelligence-api"))
                .subject(subject)
                .issuedAt(Instant.now().minusSeconds(60))
                .expiresAt(Instant.now().plusSeconds(300))
                .claim("tenant_id", tenantClaim)
                .claim("roles", List.of("tenant-user"))
                .build();
        JwtEncoder encoder = new NimbusJwtEncoder(
                new ImmutableSecret<>(SECRET.getBytes(StandardCharsets.UTF_8)));
        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
        return encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
    }
}

