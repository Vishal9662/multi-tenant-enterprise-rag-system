package com.vhgintelligence.auth.user;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

/**
 * Loads local VHG identities from the auth schema. Only ACTIVE, email-verified users may
 * authenticate. Passwords are Argon2id hashes stored with a delegating {@code {argon2id}} id.
 */
@Service
public class LocalUserDetailsService implements UserDetailsService {

    private static final Logger log = LoggerFactory.getLogger(LocalUserDetailsService.class);
    private static final String BY_EMAIL = "SELECT email, password_hash, status, email_verified "
            + "FROM users WHERE email = lower(?)";

    private final JdbcTemplate jdbcTemplate;

    public LocalUserDetailsService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public UserDetails loadUserByUsername(String username) throws UsernameNotFoundException {
        List<UserRecord> rows = jdbcTemplate.query(BY_EMAIL, (rs, i) -> new UserRecord(
                rs.getString("email"),
                rs.getString("password_hash"),
                rs.getString("status"),
                rs.getBoolean("email_verified")), username.toLowerCase());
        if (rows.isEmpty()) {
            log.warn("Local login denied: unknown email");
            throw new UsernameNotFoundException("User not found");
        }
        UserRecord row = rows.get(0);
        boolean enabled = "ACTIVE".equals(row.status()) && row.emailVerified();
        if (!enabled) {
            log.warn("Local login denied: account not active or email not verified");
        }
        return User.builder()
                .username(row.email())
                .password(row.passwordHash())
                .disabled(!enabled)
                .authorities("ROLE_USER")
                .build();
    }

    private record UserRecord(String email, String passwordHash, String status, boolean emailVerified) {
    }
}
