package com.vhgintelligence.auth.identity;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Resolves the tenant a user acts in for the next token and for {@code /me}. The selected tenant
 * is always derived from auth-service membership data: a single ACTIVE membership is used
 * automatically; with multiple ACTIVE memberships the stored server-side selection is used when it
 * still names an ACTIVE membership; otherwise no tenant is active and the caller must select one.
 */
@Component
public class TenantSelectionResolver {

    private final IdentityRepository identities;

    public TenantSelectionResolver(IdentityRepository identities) {
        this.identities = identities;
    }

    public Resolved resolve(UUID userId) {
        List<MembershipView> active = identities.findMemberships(userId).stream()
                .filter(membership -> "ACTIVE".equals(membership.status()))
                .toList();
        if (active.size() == 1) {
            return new Resolved(Optional.of(active.get(0)), active.size());
        }
        if (active.size() > 1) {
            UUID selected = identities.findSelectedTenantId(userId).orElse(null);
            if (selected != null) {
                Optional<MembershipView> match = active.stream()
                        .filter(membership -> selected.equals(membership.tenantId()))
                        .findFirst();
                if (match.isPresent()) {
                    return new Resolved(match, active.size());
                }
            }
        }
        return new Resolved(Optional.empty(), active.size());
    }

    public record Resolved(Optional<MembershipView> selected, int activeMemberships) {
    }
}
