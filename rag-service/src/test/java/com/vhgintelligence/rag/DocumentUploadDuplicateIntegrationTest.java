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
        String token = token(tenantId.toString(), "user-1", List.of(ROLE));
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
        MockMultipartFile file = new MockMultipartFile("file", "policy.txt",
                MediaType.TEXT_PLAIN_VALUE, "same content".getBytes(StandardCharsets.UTF_8));

        mockMvc.perform(multipart("/api/v1/documents").file(file).param("audienceRoles", ROLE)
                        .header("Authorization", "Bearer " + token(tenantA.toString(), "user-1", List.of(ROLE))))
                .andExpect(status().isAccepted());
        mockMvc.perform(multipart("/api/v1/documents").file(file).param("audienceRoles", ROLE)
                        .header("Authorization", "Bearer " + token(tenantB.toString(), "user-1", List.of(ROLE))))
                .andExpect(status().isAccepted());
    }

    @Test
    void deniesDocumentAccessWhenUserLacksAudienceRole() throws Exception {
        UUID tenantId = registerTenant("acl-" + UUID.randomUUID());
        MockMultipartFile file = new MockMultipartFile("file", "policy.txt",
                MediaType.TEXT_PLAIN_VALUE, "secret content".getBytes(StandardCharsets.UTF_8));
        String employeeToken = token(tenantId.toString(), "user-1", List.of("EMPLOYEE"));
        String managerToken = token(tenantId.toString(), "user-2", List.of("MANAGER"));

        String body = mockMvc.perform(multipart("/api/v1/documents").file(file).param("audienceRoles", "EMPLOYEE")
                        .header("Authorization", "Bearer " + employeeToken))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        String documentId = com.jayway.jsonpath.JsonPath.read(body, "$.documentId");

        mockMvc.perform(get("/api/v1/documents").header("Authorization", "Bearer " + managerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));

        mockMvc.perform(get("/api/v1/documents/" + documentId).header("Authorization", "Bearer " + managerToken))
                .andExpect(status().isNotFound());

        mockMvc.perform(get("/api/v1/documents/" + documentId).header("Authorization", "Bearer " + employeeToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.documentId").value(documentId));
    }

    @Test
    void uploadStoresCanonicalRoleNamesFromTheClaimWithoutALocalCatalog() throws Exception {
        UUID tenantId = registerTenant("canonical-" + UUID.randomUUID());
        MockMultipartFile file = new MockMultipartFile("file", "handbook.txt",
                MediaType.TEXT_PLAIN_VALUE, "handbook content".getBytes(StandardCharsets.UTF_8));
        // The role exists only in the validated claim, never in a rag-service catalog.
        String token = token(tenantId.toString(), "user-1", List.of("custom_role"));

        String body = mockMvc.perform(multipart("/api/v1/documents").file(file)
                        .param("audienceRoles", " custom_role ")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        String documentId = com.jayway.jsonpath.JsonPath.read(body, "$.documentId");

        String storedRole = tenantJdbcExecutor.execute(TenantId.of(tenantId), jdbc ->
                jdbc.queryForObject("""
                        select role_name from document_audience_roles
                         where tenant_id = ? and document_id = ?::uuid
                        """, String.class, tenantId, documentId));
        assertThat(storedRole).isEqualTo("CUSTOM_ROLE");
    }

    @Test
    void uploadRejectsAudienceRolesNotHeldInTheClaim() throws Exception {
        UUID tenantId = registerTenant("reject-" + UUID.randomUUID());
        MockMultipartFile file = new MockMultipartFile("file", "secret.txt",
                MediaType.TEXT_PLAIN_VALUE, "secret content".getBytes(StandardCharsets.UTF_8));

        mockMvc.perform(multipart("/api/v1/documents").file(file).param("audienceRoles", "MANAGER")
                        .header("Authorization", "Bearer " + token(tenantId.toString(), "user-1", List.of("EMPLOYEE"))))
                .andExpect(status().isForbidden());

        mockMvc.perform(multipart("/api/v1/documents").file(file).param("audienceRoles", "EMPLOYEE")
                        .header("Authorization", "Bearer " + token(tenantId.toString(), "user-1", null)))
                .andExpect(status().isForbidden());

        Integer documents = tenantJdbcExecutor.execute(TenantId.of(tenantId), jdbc ->
                jdbc.queryForObject("select count(*) from documents where tenant_id = ?", Integer.class, tenantId));
        Integer audiences = tenantJdbcExecutor.execute(TenantId.of(tenantId), jdbc ->
                jdbc.queryForObject("select count(*) from document_audience_roles where tenant_id = ?",
                        Integer.class, tenantId));
        assertThat(documents).isZero();
        assertThat(audiences).isZero();
    }

    private static String token(String tenantClaim) {
        return token(tenantClaim, "user-1", List.of(ROLE));
    }

    private static String token(String tenantClaim, String subject) {
        return token(tenantClaim, subject, List.of(ROLE));
    }

    private static String token(String tenantClaim, String subject, List<String> tenantRoles) {
        JwtClaimsSet.Builder claims = JwtClaimsSet.builder()
                .issuer("https://issuer.test")
                .audience(List.of("vhg-intelligence-api"))
                .subject(subject)
                .issuedAt(Instant.now().minusSeconds(60))
                .expiresAt(Instant.now().plusSeconds(300))
                .claim("tenant_id", tenantClaim)
                .claim("roles", List.of("tenant-user"));
        if (tenantRoles != null) {
            claims.claim("tenant_roles", tenantRoles);
        }
        JwtEncoder encoder = new NimbusJwtEncoder(
                new ImmutableSecret<>(SECRET.getBytes(StandardCharsets.UTF_8)));
        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
        return encoder.encode(JwtEncoderParameters.from(header, claims.build())).getTokenValue();
    }
}

