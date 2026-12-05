package com.vhgintelligence.rag.dev;

import java.time.Instant;

/**
 * A locally minted access token. Development only — see {@link DevTokenController}.
 *
 * @param token     the signed JWT to send as {@code Authorization: Bearer <token>}
 * @param tokenType always {@code Bearer}
 * @param tenantId  the tenant the token is scoped to
 * @param expiresAt absolute expiry
 */
public record DevTokenResponse(String token, String tokenType, String tenantId, Instant expiresAt) {
}
