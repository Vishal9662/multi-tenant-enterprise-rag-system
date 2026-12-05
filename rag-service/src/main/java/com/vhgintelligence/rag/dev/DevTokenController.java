package com.vhgintelligence.rag.dev;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Mints HS256 access tokens so the platform can be exercised without an identity provider.
 *
 * <p><strong>Development only.</strong> This controller exists solely under the {@code dev}
 * profile, is served by its own security chain, and signs with the local development secret.
 * Enabling the {@code dev} profile in a deployed environment would hand out valid tokens to
 * anyone who can reach the endpoint, which is why it is never part of the default configuration.
 */
@RestController
@Profile("dev")
@RequestMapping("/dev")
public class DevTokenController {

    private static final Duration TOKEN_TTL = Duration.ofMinutes(720);
    private static final String ISSUER = "vhg-intelligence-dev";

    private static final Logger log = LoggerFactory.getLogger(DevTokenController.class);

    private final JwtEncoder jwtEncoder;

    public DevTokenController(JwtEncoder jwtEncoder) {
        this.jwtEncoder = jwtEncoder;
    }

    @GetMapping("/token")
    public DevTokenResponse token(@RequestParam UUID tenant,
                                  @RequestParam(defaultValue = "dev-user") String subject) {
        Instant issuedAt = Instant.now();
        Instant expiresAt = issuedAt.plus(TOKEN_TTL);

        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(ISSUER)
                .subject(subject)
                .issuedAt(issuedAt)
                .expiresAt(expiresAt)
                .claim("tenant_id", tenant.toString())
                .build();

        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
        String token = jwtEncoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();

        // The token itself is never logged: it is a bearer credential.
        log.info("Minted dev token for tenant {} subject {} (expires {})", tenant, subject, expiresAt);

        return new DevTokenResponse(token, "Bearer", tenant.toString(), expiresAt);
    }
}
