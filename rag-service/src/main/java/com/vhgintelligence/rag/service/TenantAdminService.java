package com.vhgintelligence.rag.service;

import com.vhgintelligence.rag.dto.CreateTenantRequest;
import com.vhgintelligence.rag.dto.InitialTenantAdminRequest;
import com.vhgintelligence.rag.dto.InitialTenantRoleRequest;
import com.vhgintelligence.rag.dto.TenantAuditResponse;
import com.vhgintelligence.rag.dto.TenantOffboardRequest;
import com.vhgintelligence.rag.dto.TenantResponse;
import com.vhgintelligence.rag.dto.TenantStatusChangeRequest;
import com.vhgintelligence.rag.persistence.TenantRepository;
import com.vhgintelligence.rag.tenant.TenantAuditRecord;
import com.vhgintelligence.rag.tenant.TenantIdentityProvisioningClient;
import com.vhgintelligence.rag.tenant.TenantIdentityProvisioningException;
import com.vhgintelligence.rag.tenant.TenantRecord;
import com.vhgintelligence.rag.tenant.TenantStatus;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Platform-admin tenant lifecycle operations. Every mutation is transactional, optimistic-locked,
 * and paired with an append-only audit event.
 */
@Service
public class TenantAdminService {

    private static final Logger log = LoggerFactory.getLogger(TenantAdminService.class);
    private static final int MAX_PAGE_SIZE = 500;

    private final JdbcTemplate jdbcTemplate;
    private final TenantRepository tenantRepository;
    private final TenantIdentityProvisioningClient provisioningClient;

    public TenantAdminService(JdbcTemplate jdbcTemplate, TenantRepository tenantRepository,
                              TenantIdentityProvisioningClient provisioningClient) {
        this.jdbcTemplate = jdbcTemplate;
        this.tenantRepository = tenantRepository;
        this.provisioningClient = provisioningClient;
    }

    @Transactional
    public TenantResponse create(CreateTenantRequest request, String actor, String correlationId) {
        requireActor(actor);
        String name = request.name().trim();
        String slug = request.slug();
        String externalId = blankToNull(request.externalId());
        UUID id = request.tenantId() == null ? UUID.randomUUID() : request.tenantId();
        Instant now = Instant.now();
        boolean onboardingRequested = onboardingRequested(request);

        TenantRecord candidate = new TenantRecord(id, slug, name, TenantStatus.ACTIVE, externalId,
                0, now, now, null, actor, actor, null, null, null, 0, null, null);
        int inserted = tenantRepository.insertIfAbsent(jdbcTemplate, candidate);
        if (inserted == 0) {
            TenantRecord existing = tenantRepository.findById(jdbcTemplate, id)
                    .or(() -> tenantRepository.findBySlug(jdbcTemplate, slug))
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT,
                            "Tenant id or slug is already in use"));
            if (sameCreateRequest(existing, slug, name, externalId)) {
                if (onboardingRequested) {
                    // Retry of a create that included onboarding: re-run idempotent provisioning
                    // so a failed or lost provisioning response can be recovered safely.
                    log.info("Tenant create retry re-applies identity onboarding: tenantId={} slug={}",
                            existing.id(), existing.slug());
                    provisionTenantIdentity(existing.id(), request, actor, correlationId);
                }
                log.info("Tenant create retry returned existing tenant: tenantId={} slug={} status={}",
                        existing.id(), existing.slug(), existing.status());
                return TenantResponse.from(existing);
            }
            log.warn("Tenant create conflicted with an existing tenant: tenantId={} slug={}",
                    id, slug);
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Tenant id or slug is already in use");
        }

        tenantRepository.insertAudit(jdbcTemplate, new TenantAuditRecord(UUID.randomUUID(), id,
                actor, "CREATE", null, TenantStatus.ACTIVE.name(), null, correlationId, now));
        // Auth-service failures roll back tenant creation in this transaction, so a failed
        // onboarding never leaves an orphan ACTIVE tenant in the registry.
        if (onboardingRequested) {
            provisionTenantIdentity(id, request, actor, correlationId);
        }
        log.info("Tenant created: tenantId={} slug={} status={} version={} actor={} onboarding={}",
                id, slug, TenantStatus.ACTIVE, 0, actor, onboardingRequested);
        return TenantResponse.from(candidate);
    }

    private void provisionTenantIdentity(UUID tenantId, CreateTenantRequest request,
                                         String actor, String correlationId) {
        List<TenantIdentityProvisioningClient.RoleSpec> roles = request.initialRoles() == null
                ? List.of()
                : request.initialRoles().stream()
                        .map(role -> new TenantIdentityProvisioningClient.RoleSpec(
                                role.name(), blankToNull(role.description())))
                        .toList();
        InitialTenantAdminRequest admin = request.initialAdmin();
        TenantIdentityProvisioningClient.InitialAdmin initialAdmin = admin == null ? null
                : new TenantIdentityProvisioningClient.InitialAdmin(
                        admin.email(), admin.roleNames());
        try {
            TenantIdentityProvisioningClient.ProvisionResult result = provisioningClient.provision(
                    tenantId, new TenantIdentityProvisioningClient.ProvisionRequest(roles, initialAdmin));
            TenantIdentityProvisioningClient.AdminResult adminResult = result.initialAdmin();
            log.info("Tenant identity onboarding completed: tenantId={} rolesCreated={} "
                            + "initialAdminStatus={} invitationId={} actor={} correlationId={}",
                    tenantId, result.rolesCreated(),
                    adminResult == null ? "NONE" : adminResult.status(),
                    adminResult == null ? null : adminResult.invitationId(),
                    actor, correlationId);
        } catch (TenantIdentityProvisioningException ex) {
            int upstream = ex.upstreamStatus();
            log.warn("Tenant identity onboarding failed: tenantId={} upstreamStatus={} actor={} "
                            + "correlationId={} reason={}",
                    tenantId, upstream, actor, correlationId, ex.getMessage());
            if (upstream == 400) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Invalid tenant onboarding roles or initial admin");
            }
            if (upstream == 409) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "Initial tenant admin already has an active membership with different roles");
            }
            if (upstream == 401 || upstream == 403) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                        "Tenant identity provisioning failed");
            }
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Tenant identity provisioning is unavailable; retry with the same request");
        }
    }

    private static boolean onboardingRequested(CreateTenantRequest request) {
        return (request.initialRoles() != null && !request.initialRoles().isEmpty())
                || request.initialAdmin() != null;
    }

    @Transactional(readOnly = true)
    public List<TenantResponse> list(int limit) {
        return tenantRepository.findAll(jdbcTemplate, pageSize(limit)).stream()
                .map(TenantResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public TenantResponse get(UUID tenantId) {
        return TenantResponse.from(requireTenant(tenantId));
    }

    @Transactional(readOnly = true)
    public List<TenantAuditResponse> audit(UUID tenantId, int limit) {
        requireTenant(tenantId);
        return tenantRepository.findAudit(jdbcTemplate, tenantId, pageSize(limit)).stream()
                .map(TenantAuditResponse::from)
                .toList();
    }

    @Transactional
    public TenantResponse suspend(UUID tenantId, TenantStatusChangeRequest request,
                                  String actor, String correlationId) {
        return changeStatus(tenantId, TenantStatus.SUSPENDED, request, actor, correlationId);
    }

    @Transactional
    public TenantResponse restore(UUID tenantId, TenantStatusChangeRequest request,
                                  String actor, String correlationId) {
        return changeStatus(tenantId, TenantStatus.ACTIVE, request, actor, correlationId);
    }

    /**
     * Starts terminal offboarding. The request suspends the tenant in the same transaction as the
     * audit event, so access stops immediately; the purge job then removes tenant data and marks
     * the tenant {@code DELETED}. Retries return the current state without a second audit row.
     */
    @Transactional
    public TenantResponse offboard(UUID tenantId, TenantOffboardRequest request,
                                   String actor, String correlationId) {
        requireActor(actor);
        TenantRecord tenant = tenantRepository.findByIdForUpdate(jdbcTemplate, tenantId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "Tenant not found"));

        if (tenant.status() == TenantStatus.DELETED) {
            log.info("Tenant offboarding already complete: tenantId={} version={}",
                    tenantId, tenant.version());
            return TenantResponse.from(tenant);
        }
        if (!tenant.slug().equals(request.confirmSlug())) {
            log.warn("Rejected tenant offboarding: slug confirmation mismatch tenantId={} "
                    + "suppliedSlug={}", tenantId, request.confirmSlug());
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "confirmSlug does not match the tenant slug");
        }
        if (tenant.offboardingRequestedAt() != null) {
            log.info("Tenant offboarding already requested: tenantId={} status={} attempts={}",
                    tenantId, tenant.status(), tenant.offboardAttempts());
            return TenantResponse.from(tenant);
        }
        if (tenant.version() != request.expectedVersion()) {
            throw versionConflict(tenantId, request.expectedVersion(), tenant.version());
        }

        String reason = request.reason().trim();
        int updated = tenantRepository.requestOffboarding(jdbcTemplate, tenantId,
                request.expectedVersion(), reason, correlationId, actor);
        if (updated != 1) {
            TenantRecord current = requireTenant(tenantId);
            throw versionConflict(tenantId, request.expectedVersion(), current.version());
        }

        tenantRepository.insertAudit(jdbcTemplate, new TenantAuditRecord(UUID.randomUUID(), tenantId,
                actor, "OFFBOARD_REQUEST", tenant.status().name(), TenantStatus.SUSPENDED.name(),
                reason, correlationId, Instant.now()));
        TenantRecord updatedTenant = requireTenant(tenantId);
        log.info("Tenant offboarding requested: tenantId={} slug={} from={} to={} version={} "
                        + "actor={} correlationId={}",
                tenantId, updatedTenant.slug(), tenant.status(), updatedTenant.status(),
                updatedTenant.version(), actor, correlationId);
        return TenantResponse.from(updatedTenant);
    }

    private TenantResponse changeStatus(UUID tenantId, TenantStatus target,
                                        TenantStatusChangeRequest request,
                                        String actor, String correlationId) {
        requireActor(actor);
        TenantRecord tenant = requireTenant(tenantId);
        int expectedVersion = request.expectedVersion();
        String reason = request.reason().trim();

        if (tenant.status() == TenantStatus.DELETED) {
            log.warn("Rejected lifecycle change for offboarded tenant: tenantId={} target={}",
                    tenantId, target);
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "A DELETED tenant cannot change lifecycle state");
        }
        if (target == TenantStatus.ACTIVE && tenant.offboardingRequestedAt() != null) {
            log.warn("Rejected restore of a tenant being offboarded: tenantId={}", tenantId);
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "A tenant that is being offboarded cannot be restored");
        }
        if (tenant.status() == target) {
            if (tenant.version() == expectedVersion) {
                log.info("Tenant lifecycle already at target state: tenantId={} status={} version={}",
                        tenantId, target, tenant.version());
                return TenantResponse.from(tenant);
            }
            throw versionConflict(tenantId, expectedVersion, tenant.version());
        }
        if (target == TenantStatus.SUSPENDED && tenant.status() != TenantStatus.ACTIVE
                || target == TenantStatus.ACTIVE && tenant.status() != TenantStatus.SUSPENDED) {
            log.warn("Rejected invalid tenant lifecycle transition: tenantId={} from={} to={}",
                    tenantId, tenant.status(), target);
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Cannot transition tenant from " + tenant.status() + " to " + target);
        }

        int updated = tenantRepository.updateLifecycle(jdbcTemplate, tenantId, expectedVersion,
                target, null, actor);
        if (updated != 1) {
            TenantRecord current = requireTenant(tenantId);
            throw versionConflict(tenantId, expectedVersion, current.version());
        }

        String action = target == TenantStatus.SUSPENDED ? "SUSPEND" : "RESTORE";
        tenantRepository.insertAudit(jdbcTemplate, new TenantAuditRecord(UUID.randomUUID(), tenantId,
                actor, action, tenant.status().name(), target.name(), reason, correlationId,
                Instant.now()));
        TenantRecord updatedTenant = requireTenant(tenantId);
        log.info("Tenant lifecycle changed: tenantId={} from={} to={} version={} actor={}",
                tenantId, tenant.status(), target, updatedTenant.version(), actor);
        return TenantResponse.from(updatedTenant);
    }

    private TenantRecord requireTenant(UUID tenantId) {
        return tenantRepository.findById(jdbcTemplate, tenantId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "Tenant not found"));
    }

    private static boolean sameCreateRequest(TenantRecord existing, String slug, String name,
                                             String externalId) {
        return existing.slug().equals(slug)
                && existing.name().equals(name)
                && Objects.equals(existing.externalId(), externalId);
    }

    private static void requireActor(String actor) {
        if (actor == null || actor.isBlank()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Authenticated admin subject is required");
        }
    }

    private static int pageSize(int limit) {
        return Math.max(1, Math.min(limit, MAX_PAGE_SIZE));
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static ResponseStatusException versionConflict(UUID tenantId, int expected, int actual) {
        log.warn("Tenant lifecycle version conflict: tenantId={} expectedVersion={} actualVersion={}",
                tenantId, expected, actual);
        return new ResponseStatusException(HttpStatus.CONFLICT,
                "Tenant changed since it was read; reload and retry");
    }
}
