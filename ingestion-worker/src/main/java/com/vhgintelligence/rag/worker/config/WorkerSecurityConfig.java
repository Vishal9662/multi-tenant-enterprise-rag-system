package com.vhgintelligence.rag.worker.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Explicit, deny-by-default security for the ingestion worker.
 *
 * <p>The worker exposes no product API: only operational probes are reachable, without a generated
 * basic-auth password. Everything else is denied so a transitive webmvc starter cannot accidentally
 * publish an unauthenticated endpoint on port 8181.
 */
@Configuration
@EnableWebSecurity
public class WorkerSecurityConfig {

    private static final Logger log = LoggerFactory.getLogger(WorkerSecurityConfig.class);

    @Bean
    SecurityFilterChain workerSecurityFilterChain(HttpSecurity http) throws Exception {
        log.info("Configuring ingestion worker edge security: public=[/actuator/health/**,"
                + "/actuator/info,/actuator/prometheus]; all other paths denied; stateless");
        http
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .httpBasic(basic -> basic.disable())
                .formLogin(form -> form.disable())
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/actuator/health/**", "/actuator/info", "/actuator/prometheus")
                        .permitAll()
                        .anyRequest().denyAll());
        return http.build();
    }
}
