package com.vhgintelligence.rag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import com.vhgintelligence.rag.persistence.TenantJdbcExecutor;
import com.vhgintelligence.rag.support.PostgresBackedTest;
import com.vhgintelligence.rag.tenant.TenantId;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties = "vhg.security.jwt.secret=" + ProfileAndSchemaIntegrationTest.SECRET)
@AutoConfigureMockMvc
class ProfileAndSchemaIntegrationTest extends PostgresBackedTest {

    static final String SECRET = "vhg-profile-schema-test-secret-0123456789";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TenantJdbcExecutor tenantJdbcExecutor;

    @Test
    void meDerivesTenantRolesOnlyFromTheTenantRolesClaim() throws Exception {
        mockMvc.perform(get("/api/v1/me")
                        .header("Authorization", "Bearer " + token("user-1", null,
                                List.of("vhg-platform-admin"), List.of("tenant-user", " tenant-admin ", " "))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.subject").value("user-1"))
                .andExpect(jsonPath("$.admin").value(true))
                .andExpect(jsonPath("$.roles.length()").value(2))
                .andExpect(jsonPath("$.roles[0]").value("TENANT-ADMIN"))
                .andExpect(jsonPath("$.roles[1]").value("TENANT-USER"));
    }

    @Test
    void meDoesNotFallBackToPlatformRoleAuthoritiesWhenTenantRolesClaimIsMissing() throws Exception {
        mockMvc.perform(get("/api/v1/me")
                        .header("Authorization", "Bearer " + token("admin-1", UUID.randomUUID().toString(),
                                List.of("vhg-platform-admin"), null)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.admin").value(true))
                .andExpect(jsonPath("$.roles.length()").value(0));
    }

    @Test
    void v13StoresAudienceRoleNamesAndDropsTheV12MembershipTables() {
        Integer roleNameColumns = jdbcTemplate.queryForObject("""
                select count(*) from information_schema.columns
                 where table_schema = 'public'
                   and table_name = 'document_audience_roles'
                   and column_name = 'role_name'
                """, Integer.class);
        Integer roleIdColumns = jdbcTemplate.queryForObject("""
                select count(*) from information_schema.columns
                 where table_schema = 'public'
                   and table_name = 'document_audience_roles'
                   and column_name = 'role_id'
                """, Integer.class);
        assertThat(roleNameColumns).isEqualTo(1);
        assertThat(roleIdColumns).isZero();

        Integer v12Tables = jdbcTemplate.queryForObject("""
                select count(*) from information_schema.tables
                 where table_schema = 'public'
                   and table_name in ('tenant_roles', 'tenant_members', 'tenant_member_roles')
                """, Integer.class);
        assertThat(v12Tables).isZero();

        UUID tenantId = registerTenant("schema-" + UUID.randomUUID());
        UUID documentId = UUID.randomUUID();
        assertThatThrownBy(() -> tenantJdbcExecutor.execute(TenantId.of(tenantId), jdbc -> {
            jdbc.update("""
                    insert into documents (id, tenant_id, filename, content_type, size_bytes, status)
                    values (?, ?, 'policy.txt', 'text/plain', 5, 'READY')
                    """, documentId, tenantId);
            jdbc.update("""
                    insert into document_audience_roles (tenant_id, document_id, role_name, created_at, created_by)
                    values (?, ?, 'lowercase', now(), 'test')
                    """, tenantId, documentId);
            return null;
        })).isInstanceOf(DataIntegrityViolationException.class);
    }

    private static String token(String subject, String tenantId, List<String> platformRoles,
                                List<String> tenantRoles) {
        JwtClaimsSet.Builder claims = JwtClaimsSet.builder()
                .issuer("https://issuer.test")
                .audience(List.of("vhg-intelligence-api"))
                .subject(subject)
                .issuedAt(Instant.now().minusSeconds(60))
                .expiresAt(Instant.now().plusSeconds(300))
                .claim("roles", platformRoles);
        if (tenantId != null) {
            claims.claim("tenant_id", tenantId);
        }
        if (tenantRoles != null) {
            claims.claim("tenant_roles", tenantRoles);
        }
        JwtEncoder encoder = new NimbusJwtEncoder(
                new ImmutableSecret<>(SECRET.getBytes(StandardCharsets.UTF_8)));
        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
        return encoder.encode(JwtEncoderParameters.from(header, claims.build())).getTokenValue();
    }
}
