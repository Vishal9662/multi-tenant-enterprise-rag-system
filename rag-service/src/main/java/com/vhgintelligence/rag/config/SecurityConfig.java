package com.vhgintelligence.rag.config;

import com.vhgintelligence.rag.tenant.TenantContextFilter;
import tools.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;

/**
 * Stateless resource-server security for the API (ADR-0002).
 *
 * <p>Every request except health probes must carry a valid JWT. The tenant filter runs inside
 * this chain, after authentication and before authorization decisions that depend on the tenant.
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

    private static final Logger log = LoggerFactory.getLogger(SecurityConfig.class);

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http,
                                            TenantContextFilter tenantContextFilter) throws Exception {
        log.info("Configuring stateless JWT security: public paths /actuator/health/**, "
                + "/actuator/info; everything else requires a valid token");
        http
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/actuator/health/**", "/actuator/info").permitAll()
                        .anyRequest().authenticated())
                .oauth2ResourceServer(oauth2 -> oauth2.jwt(Customizer.withDefaults()))
                .addFilterAfter(tenantContextFilter, AuthorizationFilter.class);
        return http.build();
    }

    @Bean
    TenantContextFilter tenantContextFilter(ObjectMapper objectMapper) {
        return new TenantContextFilter(objectMapper);
    }

    /** Prevents double execution: the filter must only run inside the security chain. */
    @Bean
    FilterRegistrationBean<TenantContextFilter> tenantContextFilterRegistration(TenantContextFilter filter) {
        FilterRegistrationBean<TenantContextFilter> registration = new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }
}
