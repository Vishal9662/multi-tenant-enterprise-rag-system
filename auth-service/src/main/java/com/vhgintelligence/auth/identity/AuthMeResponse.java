package com.vhgintelligence.auth.identity;

import java.util.List;

public record AuthMeResponse(String userId, String email, String displayName,
                             boolean emailVerified, List<String> platformRoles,
                             List<MembershipView> memberships) {
}
