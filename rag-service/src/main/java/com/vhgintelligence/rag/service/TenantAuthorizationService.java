package com.vhgintelligence.rag.service;

import com.vhgintelligence.rag.dto.CreateTenantRoleRequest;
import com.vhgintelligence.rag.dto.InviteTenantMemberRequest;
import com.vhgintelligence.rag.dto.TenantMemberResponse;
import com.vhgintelligence.rag.dto.TenantRoleResponse;
import com.vhgintelligence.rag.persistence.TenantAuthorizationRepository;
import com.vhgintelligence.rag.persistence.TenantJdbcExecutor;
import com.vhgintelligence.rag.tenant.TenantId;
import com.vhgintelligence.rag.tenant.TenantMemberRecord;
import com.vhgintelligence.rag.tenant.TenantRoleRecord;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class TenantAuthorizationService {

    private static final Logger log = LoggerFactory.getLogger(TenantAuthorizationService.class);
    public static final String TENANT_ADMIN_ROLE = "TENANT_ADMIN";

    private final TenantJdbcExecutor tenantJdbc;
    private final TenantAuthorizationRepository repository;

    public TenantAuthorizationService(TenantJdbcExecutor tenantJdbc,
                                      TenantAuthorizationRepository repository) {
        this.tenantJdbc = tenantJdbc;
        this.repository = repository;
    }

    public List<TenantRoleResponse> listRoles(TenantId tenantId, String issuer, String subject) {
        requireTenantAdmin(tenantId, issuer, subject);
        return tenantJdbc.execute(tenantId, jdbc -> repository.listRoles(jdbc).stream()
                .map(TenantRoleResponse::from).toList());
    }

    public TenantRoleResponse createRole(TenantId tenantId, String issuer, String subject,
                                         CreateTenantRoleRequest request, String actor) {
        requireTenantAdmin(tenantId, issuer, subject);
        String name = normalizeRoleName(request.name());
        TenantRoleRecord record = new TenantRoleRecord(UUID.randomUUID(), tenantId.value(), name,
                blankToNull(request.description()), Instant.now(), Instant.now());
        return tenantJdbc.execute(tenantId, jdbc -> {
            if (!repository.findRolesByNames(jdbc, List.of(name)).isEmpty()) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Role already exists");
            }
            repository.insertRole(jdbc, record);
            log.info("Tenant role created: tenantId={} role={} actor={}", tenantId, name, actor);
            return TenantRoleResponse.from(record);
        });
    }

    public List<TenantMemberResponse> listMembers(TenantId tenantId, String issuer, String subject) {
        requireTenantAdmin(tenantId, issuer, subject);
        return tenantJdbc.execute(tenantId, jdbc -> repository.listMembers(jdbc).stream()
                .map(m -> TenantMemberResponse.from(m, repository.findRoleNamesForMember(jdbc, m.id())))
                .toList());
    }

    public TenantMemberResponse inviteMember(TenantId tenantId, String issuer, String subject,
                                             InviteTenantMemberRequest request, String actor) {
        requireTenantAdmin(tenantId, issuer, subject);
        List<String> roleNames = normalizeRoleNames(request.roles());
        TenantMemberRecord member = new TenantMemberRecord(UUID.randomUUID(), tenantId.value(),
                request.issuer().trim(), request.subject().trim(), blankToNull(request.email()),
                blankToNull(request.displayName()), "INVITED", Instant.now(), Instant.now(), actor, actor);
        return tenantJdbc.execute(tenantId, jdbc -> {
            List<TenantRoleRecord> roles = repository.findRolesByNames(jdbc, roleNames);
            ensureAllRolesFound(roleNames, roles);
            if (repository.findMemberByIdentity(jdbc, member.issuer(), member.subject()).isPresent()) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Tenant member already exists");
            }
            repository.insertMember(jdbc, member);
            repository.replaceMemberRoles(jdbc, tenantId.value(), member.id(),
                    roles.stream().map(TenantRoleRecord::id).toList(), actor);
            log.info("Tenant member invited: tenantId={} memberId={} actor={} roleCount={}",
                    tenantId, member.id(), actor, roles.size());
            return TenantMemberResponse.from(member, roles.stream().map(TenantRoleRecord::name).toList());
        });
    }

    public List<String> effectiveRoles(TenantId tenantId, String issuer, String subject) {
        return tenantJdbc.execute(tenantId, jdbc -> repository.findEffectiveRoleNames(jdbc, issuer, subject));
    }

    public void requireTenantAdmin(TenantId tenantId, String issuer, String subject) {
        List<String> roles = effectiveRoles(tenantId, issuer, subject);
        if (!roles.contains(TENANT_ADMIN_ROLE)) {
            log.warn("Tenant admin access denied: tenantId={} subjectPresent={} issuerPresent={}",
                    tenantId, subject != null, issuer != null);
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Tenant admin role required");
        }
    }

    public List<TenantRoleRecord> resolveGrantableRoles(TenantId tenantId, String issuer, String subject,
                                                        List<String> requestedRoles) {
        List<String> roleNames = normalizeRoleNames(requestedRoles);
        return tenantJdbc.execute(tenantId, jdbc -> {
            List<String> effective = repository.findEffectiveRoleNames(jdbc, issuer, subject);
            if (effective.isEmpty()) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "No active tenant membership");
            }
            for (String role : roleNames) {
                if (!effective.contains(role)) {
                    throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                            "Cannot grant role not held by caller: " + role);
                }
            }
            List<TenantRoleRecord> roles = repository.findRolesByNames(jdbc, roleNames);
            ensureAllRolesFound(roleNames, roles);
            return roles;
        });
    }

    private static void ensureAllRolesFound(List<String> requested, List<TenantRoleRecord> found) {
        Set<String> foundNames = new LinkedHashSet<>();
        for (TenantRoleRecord role : found) {
            foundNames.add(role.name());
        }
        for (String name : requested) {
            if (!foundNames.contains(name)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown tenant role: " + name);
            }
        }
    }

    private static List<String> normalizeRoleNames(List<String> roles) {
        if (roles == null || roles.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "At least one role is required");
        }
        Set<String> normalized = new LinkedHashSet<>();
        for (String role : roles) {
            normalized.add(normalizeRoleName(role));
        }
        return List.copyOf(normalized);
    }

    private static String normalizeRoleName(String role) {
        if (role == null || role.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Role name is required");
        }
        return role.trim().toUpperCase(Locale.ROOT);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
