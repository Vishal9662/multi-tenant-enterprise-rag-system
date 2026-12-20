package com.vhgintelligence.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.vhgintelligence.auth.support.AuthIntegrationTest;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import com.vhgintelligence.auth.user.LocalUserDetailsService;

class LocalUserAuthenticationTest extends AuthIntegrationTest {

    @Autowired
    private LocalUserDetailsService userDetailsService;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void passwordHashesUseArgon2idAndVerify() {
        String hash = passwordEncoder.encode("correct horse battery staple");
        assertThat(hash).startsWith("{argon2id}");
        assertThat(passwordEncoder.matches("correct horse battery staple", hash)).isTrue();
        assertThat(passwordEncoder.matches("wrong", hash)).isFalse();
    }

    @Test
    void loadsOnlyActiveVerifiedUsers() {
        String email = "user-" + UUID.randomUUID() + "@example.com";
        String hash = passwordEncoder.encode("pw");
        jdbcTemplate.update("INSERT INTO users (id, email, display_name, status, email_verified, password_hash) "
                + "VALUES (?, ?, ?, ?, TRUE, ?)", UUID.randomUUID(), email, "Test User", "ACTIVE", hash);

        UserDetails details = userDetailsService.loadUserByUsername(email.toUpperCase());
        assertThat(details.isEnabled()).isTrue();
        assertThat(passwordEncoder.matches("pw", details.getPassword())).isTrue();

        jdbcTemplate.update("UPDATE users SET status = 'DISABLED' WHERE email = ?", email);
        assertThat(userDetailsService.loadUserByUsername(email).isEnabled()).isFalse();
    }

    @Test
    void unknownUserIsRejected() {
        assertThatThrownBy(() -> userDetailsService.loadUserByUsername("missing@example.com"))
                .isInstanceOf(UsernameNotFoundException.class);
    }
}
