package com.vhgintelligence.auth.identity;

import java.util.List;
import java.util.UUID;

public record MembershipView(UUID membershipId, UUID tenantId, String status, List<String> roles) {
}
