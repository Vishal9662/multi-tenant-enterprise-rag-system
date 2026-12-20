package com.vhgintelligence.auth.identity;

import java.util.UUID;

public record UserIdentity(UUID id, String email, String displayName, String status, boolean emailVerified) {
}
