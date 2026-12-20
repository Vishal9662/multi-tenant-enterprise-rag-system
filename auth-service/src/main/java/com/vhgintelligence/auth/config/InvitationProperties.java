package com.vhgintelligence.auth.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings for one-time tenant invitations.
 *
 * @param from address used as the SMTP sender; must be set outside tests
 * @param ttl  lifetime of an invitation link
 */
@ConfigurationProperties(prefix = "vhg.auth.invitation")
public record InvitationProperties(String from, Duration ttl) {
}
