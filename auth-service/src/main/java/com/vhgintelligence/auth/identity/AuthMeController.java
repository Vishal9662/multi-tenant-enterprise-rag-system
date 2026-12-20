package com.vhgintelligence.auth.identity;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthMeController {

    private static final Logger log = LoggerFactory.getLogger(AuthMeController.class);
    private final IdentityRepository identities;

    public AuthMeController(IdentityRepository identities) {
        this.identities = identities;
    }

    @GetMapping("/me")
    public AuthMeResponse me(Authentication authentication) {
        String email = authentication == null ? null : authentication.getName();
        if (email == null || email.isBlank()) {
            throw new org.springframework.security.authentication.BadCredentialsException("Unauthenticated");
        }
        UserIdentity user = identities.findByEmail(email)
                .orElseThrow(() -> new org.springframework.security.authentication.BadCredentialsException("Unknown user"));
        List<String> platformRoles = identities.findPlatformRoles(user.id());
        List<MembershipView> memberships = identities.findMemberships(user.id());
        log.info("Auth /me resolved: userId={} memberships={} platformRoles={}",
                user.id(), memberships.size(), platformRoles.size());
        return new AuthMeResponse(user.id().toString(), user.email(), user.displayName(),
                user.emailVerified(), platformRoles, memberships);
    }
}
