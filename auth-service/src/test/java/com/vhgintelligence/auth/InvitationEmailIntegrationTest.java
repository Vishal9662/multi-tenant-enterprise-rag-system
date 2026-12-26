package com.vhgintelligence.auth;

import static org.assertj.core.api.Assertions.assertThat;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import com.vhgintelligence.auth.support.AuthIntegrationTest;
import com.vhgintelligence.auth.support.RecordingInvitationMailer;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

class InvitationEmailIntegrationTest extends AuthIntegrationTest {

    @Autowired JdbcTemplate jdbc;
    @Autowired JWKSource<SecurityContext> jwkSource;
    @Autowired RecordingInvitationMailer mailer;
    @Autowired ObjectMapper objectMapper;

    private final HttpClient client = HttpClient.newHttpClient();
    private UUID adminId;
    private UUID tenantId;
    private String adminEmail;
    private String adminToken;

    @BeforeEach
    void setUp() throws Exception {
        mailer.reset();
        ensureRole("TENANT-USER");
        ensureRole("TENANT-ADMIN");
        tenantId = UUID.randomUUID();
        adminId = UUID.randomUUID();
        adminEmail = "admin-" + UUID.randomUUID() + "@example.com";
        jdbc.update("insert into users (id,email,display_name,status,email_verified,password_hash,created_at,updated_at) "
                + "values (?,?,?,'ACTIVE',true,?,now(),now())",
                adminId, adminEmail, "Admin", "{noop}x");
        jdbc.update("insert into platform_memberships (user_id,role_id,assigned_at) values (?,'00000000-0000-0000-0000-000000000001',now())",
                adminId);
        adminToken = token(adminEmail, List.of("vhg-platform-admin"));
    }

    @Test
    void inviteIsEmailedWithHashOnlyStorageAndAudited() throws Exception {
        HttpResponse<String> response = invite("new@example.com", List.of("tenant-user"));
        assertThat(response.statusCode()).isEqualTo(200);

        JsonNode body = objectMapper.readTree(response.body());
        assertThat(body.get("status").asText()).isEqualTo("INVITED");
        assertThat(body.has("invitationUrl")).isFalse();
        assertThat(response.body()).doesNotContain("token=");

        assertThat(mailer.sent()).hasSize(1);
        var mail = mailer.sent().get(0);
        assertThat(mail.toEmail()).isEqualTo("new@example.com");
        assertThat(mail.tenantId()).isEqualTo(tenantId);
        assertThat(mail.url()).startsWith("http://localhost:4200/invite?token=");
        String token = mail.url().substring(mail.url().indexOf("token=") + 6);
        assertThat(token).hasSize(64);

        String storedHash = jdbc.queryForObject("select token_hash from invitations where id=?", String.class,
                UUID.fromString(body.get("invitationId").asText()));
        assertThat(storedHash).isEqualTo(sha256(token));
        assertThat(jdbc.queryForObject("select invited_by from invitations where id=?", String.class,
                UUID.fromString(body.get("invitationId").asText()))).isEqualTo(adminId.toString());
        java.sql.Timestamp expiresAt = jdbc.queryForObject("select expires_at from invitations where id=?",
                java.sql.Timestamp.class, UUID.fromString(body.get("invitationId").asText()));
        assertThat(expiresAt.toInstant()).isAfter(Instant.now());

        List<String> events = jdbc.query("select event_type from identity_audit_events where tenant_id=? "
                + "order by event_type", (rs, row) -> rs.getString("event_type"), tenantId);
        assertThat(events).containsExactly("INVITATION_CREATED", "INVITATION_EMAIL_SENT");
        String actor = jdbc.queryForObject("select actor_user_id from identity_audit_events "
                        + "where event_type='INVITATION_CREATED' and tenant_id=?", String.class, tenantId);
        assertThat(UUID.fromString(actor)).isEqualTo(adminId);
    }

    @Test
    void acceptanceUsesEmailedTokenAndIsAudited() throws Exception {
        HttpResponse<String> invite = invite("accept@example.com", List.of("tenant-admin"));
        assertThat(invite.statusCode()).isEqualTo(200);
        String token = mailer.sent().get(0).url().substring(mailer.sent().get(0).url().indexOf("token=") + 6);

        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/auth/invitations/accept"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(
                        java.util.Map.of("token", token,
                                "displayName", "Accepted User",
                                "password", "LongEnoughPassword123!"))))
                .build();
        HttpResponse<String> accepted = client.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(accepted.statusCode()).isEqualTo(200);
        assertThat(accepted.body()).contains("\"status\":\"ACTIVE\"");

        assertThat(jdbc.queryForObject("select i.status || '/' || tm.status from invitations i "
                + "join tenant_memberships tm on tm.tenant_id=i.tenant_id where i.tenant_id=?", String.class, tenantId))
                .isEqualTo("ACCEPTED/ACTIVE");
        assertThat(jdbc.query("select event_type from identity_audit_events where tenant_id=? order by event_type",
                (rs, row) -> rs.getString("event_type"), tenantId))
                .contains("INVITATION_ACCEPTED");
    }

    @Test
    void reissuingInvitationRevokesAndAuditsPreviousOne() throws Exception {
        HttpResponse<String> first = invite("reinvite@example.com", List.of("tenant-user"));
        UUID firstId = UUID.fromString(objectMapper.readTree(first.body()).get("invitationId").asText());
        HttpResponse<String> second = invite("REINVITE@example.com", List.of("tenant-admin"));
        assertThat(second.statusCode()).isEqualTo(200);

        assertThat(jdbc.queryForObject("select status from invitations where id=?", String.class, firstId))
                .isEqualTo("REVOKED");
        assertThat(jdbc.query("select event_type from identity_audit_events where invitation_id=?",
                (rs, row) -> rs.getString("event_type"), firstId)).contains("INVITATION_REVOKED");
    }

    @Test
    void smtpFailureLeavesNoInvitationAndRecordsFailure() throws Exception {
        mailer.failNext();
        HttpResponse<String> response = invite("failed@example.com", List.of("tenant-user"));
        assertThat(response.statusCode()).isEqualTo(503);

        Integer count = jdbc.queryForObject("select count(*) from invitations where email='failed@example.com'",
                Integer.class);
        assertThat(count).isZero();
        List<String> reasons = jdbc.query("select reason from identity_audit_events "
                        + "where event_type='INVITATION_EMAIL_FAILED' and tenant_id=?",
                (rs, row) -> rs.getString("reason"), tenantId);
        assertThat(reasons).containsExactly("SMTP_ERROR");
    }

    private HttpResponse<String> invite(String email, List<String> roles) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port
                        + "/api/v1/auth/admin/tenants/" + tenantId + "/members/invite"))
                .header("Authorization", "Bearer " + adminToken)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(
                        new InvitePayload(email, roles))))
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private void ensureRole(String roleName) {
        if (jdbc.query("select id from roles where scope='TENANT' and name=?",
                (rs, row) -> UUID.fromString(rs.getString("id")), roleName).isEmpty()) {
            jdbc.update("insert into roles (id,scope,name,description,created_at) values (?,'TENANT',?,'t',now())",
                    UUID.randomUUID(), roleName);
        }
    }

    private String token(String subject, List<String> roles) {
        NimbusJwtEncoder encoder = new NimbusJwtEncoder(jwkSource);
        return encoder.encode(JwtEncoderParameters.from(JwtClaimsSet.builder()
                .issuer("http://localhost:8083")
                .subject(subject)
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300))
                .claim("roles", roles)
                .build())).getTokenValue();
    }

    private static String sha256(String value) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        return HexFormat.of().formatHex(digest);
    }

    private record InvitePayload(String email, List<String> roleNames) {}
}
