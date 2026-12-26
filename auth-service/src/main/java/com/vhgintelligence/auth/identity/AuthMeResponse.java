package com.vhgintelligence.auth.identity;

import java.util.List;
import java.util.UUID;

public record AuthMeResponse(String userId, String email, String displayName,
                             boolean emailVerified, List<String> platformRoles,
                             List<MembershipView> memberships,
                             UUID activeTenantId, List<String> activeTenantRoles) {
}
