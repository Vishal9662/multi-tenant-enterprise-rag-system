package com.vhgintelligence.rag.dev;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Isolates the development token endpoint from the API's authentication rules.
 *
 * <p>Ordered first so it takes precedence over the main chain. It matches only {@code /dev/**},
 * so production traffic can never fall through to it, and the whole class disappears when the
 * {@code dev} profile is not active.
 */
@Configuration
@Profile("dev")
public class DevSecurityConfig {

    @Bean
    @Order(1)
    SecurityFilterChain devEndpoints(HttpSecurity http) throws Exception {
        http
                .securityMatcher("/dev/**")
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth.anyRequest().permitAll());
        return http.build();
    }
}
