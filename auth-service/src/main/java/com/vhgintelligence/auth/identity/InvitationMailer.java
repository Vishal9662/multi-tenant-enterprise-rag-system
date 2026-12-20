package com.vhgintelligence.auth.identity;

import java.time.Instant;
import java.util.UUID;

/**
 * Boundary for delivering a one-time invitation link. The raw token exists only in the mail
 * message; the database stores a hash and the response never contains the URL.
 */
public interface InvitationMailer {

    void send(InvitationMail mail);

    record InvitationMail(UUID invitationId, UUID tenantId, String toEmail, String url, Instant expiresAt) {
    }
}
