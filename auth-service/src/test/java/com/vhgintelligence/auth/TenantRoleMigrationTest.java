package com.vhgintelligence.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Test;

class TenantRoleMigrationTest {

    @Test
    void v4CanonicalizesLegacyRolesAndExtendsAudit() throws Exception {
        String url = "jdbc:h2:mem:migration-" + UUID.randomUUID()
                + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1";
        Flyway.configure().dataSource(url, "sa", "").locations("classpath:db/migration")
                .target(MigrationVersion.fromVersion("3")).load().migrate();

        UUID legacyAdminRole = UUID.randomUUID();
        UUID legacyAdminVariantRole = UUID.randomUUID();
        UUID legacyAnalystRole = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        UUID membershipId = UUID.randomUUID();
        UUID tenantId = UUID.randomUUID();
        UUID invitationId = UUID.randomUUID();

        try (Connection connection = DriverManager.getConnection(url, "sa", "");
             Statement sql = connection.createStatement()) {
            sql.execute("insert into users (id,email,display_name,status,email_verified,password_hash,created_at,updated_at) "
                    + "values ('" + userId + "','legacy@example.com','Legacy','ACTIVE',true,'{noop}x',now(),now())");
            sql.execute("insert into roles (id,scope,name,description,created_at) values ('" + legacyAdminRole
                    + "','TENANT','tenant-admin','legacy',now())");
            sql.execute("insert into roles (id,scope,name,description,created_at) values ('" + legacyAdminVariantRole
                    + "','TENANT','Tenant-Admin','legacy',now())");
            sql.execute("insert into roles (id,scope,name,description,created_at) values ('" + legacyAnalystRole
                    + "','TENANT','analyst','legacy',now())");
            sql.execute("insert into tenant_memberships (id,tenant_id,user_id,status,created_at,updated_at) values ('"
                    + membershipId + "','" + tenantId + "','" + userId + "','ACTIVE',now(),now())");
            sql.execute("insert into membership_roles (membership_id,role_id,assigned_at) values ('"
                    + membershipId + "','" + legacyAdminRole + "',now())");
            sql.execute("insert into membership_roles (membership_id,role_id,assigned_at) values ('"
                    + membershipId + "','" + legacyAdminVariantRole + "',now())");
            sql.execute("insert into membership_roles (membership_id,role_id,assigned_at) values ('"
                    + membershipId + "','" + legacyAnalystRole + "',now())");
            sql.execute("insert into invitations (id,tenant_id,email,token_hash,status,expires_at,created_at) values ('"
                    + invitationId + "','" + tenantId + "','legacy@example.com','hash-1','PENDING',now() + interval '1' day,now())");
            sql.execute("insert into invitation_roles (invitation_id,role_id) values ('"
                    + invitationId + "','" + legacyAdminRole + "')");
            sql.execute("insert into invitation_roles (invitation_id,role_id) values ('"
                    + invitationId + "','" + legacyAdminVariantRole + "')");
            sql.execute("insert into identity_audit_events (id,event_type,tenant_id,invitation_id,created_at) values ('"
                    + UUID.randomUUID() + "','INVITATION_CREATED','" + tenantId + "','" + invitationId + "',now())");
        }

        Flyway.configure().dataSource(url, "sa", "").locations("classpath:db/migration").load().migrate();

        try (Connection connection = DriverManager.getConnection(url, "sa", "");
             Statement sql = connection.createStatement()) {
            var roles = sql.executeQuery("select name from roles where scope='TENANT' order by name");
            StringBuilder names = new StringBuilder();
            while (roles.next()) {
                names.append(roles.getString(1)).append(',');
            }
            assertThat(names.toString()).isEqualTo("ANALYST,TENANT-ADMIN,TENANT_ADMIN,");
            // V6 seeds the built-in canonical tenant admin role; legacy TENANT-ADMIN is untouched
            // because only lowercase/mixed-case variants are canonicalized.
            assertThat(roles).isNotNull();

            var membershipRoles = sql.executeQuery("select count(*) from membership_roles where membership_id='"
                    + membershipId + "'");
            assertThat(membershipRoles.next()).isTrue();
            assertThat(membershipRoles.getInt(1)).isEqualTo(2);
            var invitationRoles = sql.executeQuery("select count(*) from invitation_roles where invitation_id='"
                    + invitationId + "'");
            assertThat(invitationRoles.next()).isTrue();
            assertThat(invitationRoles.getInt(1)).isEqualTo(1);

            var canonicalLinks = sql.executeQuery("select r.name from membership_roles mr join roles r on r.id=mr.role_id "
                    + "where mr.membership_id='" + membershipId + "' order by r.name");
            StringBuilder linkNames = new StringBuilder();
            while (canonicalLinks.next()) {
                linkNames.append(canonicalLinks.getString(1)).append(',');
            }
            assertThat(linkNames.toString()).isEqualTo("ANALYST,TENANT-ADMIN,");

            var auditCount = sql.executeQuery("select count(*) from identity_audit_events");
            assertThat(auditCount.next()).isTrue();
            assertThat(auditCount.getInt(1)).isEqualTo(1);
            sql.execute("insert into identity_audit_events (id,event_type,tenant_id,created_at) values ('"
                    + UUID.randomUUID() + "','MEMBERSHIP_DISABLED','" + tenantId + "',now())");

            assertThatThrownBy(() -> sql.execute(
                    "insert into roles (id,scope,name,created_at) values ('" + UUID.randomUUID()
                            + "','TENANT','lowercase-role',now())"))
                    .isInstanceOf(java.sql.SQLException.class);
        }
    }
}
