package com.vhgintelligence.gateway.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.oauth2.server.resource.authentication.ReactiveJwtAuthenticationConverter;
import org.springframework.security.web.server.SecurityWebFilterChain;

/**
 * Edge security: no request reaches a downstream service without a valid token (ADR-0002).
 *
 * <p>The gateway validates the token but does not interpret the tenant. Downstream services
 * re-validate independently, so a direct call cannot forge a tenant. Admin control-plane paths are
 * additionally restricted to the configured platform-admin role.
 */
@Configuration
@EnableWebFluxSecurity
public class GatewaySecurityConfig {

    private static final Logger log = LoggerFactory.getLogger(GatewaySecurityConfig.class);

    @Bean
    SecurityWebFilterChain securityWebFilterChain(ServerHttpSecurity http,
                                                  AdminSecurityProperties adminProperties) {
        ReactiveJwtAuthenticationConverter authenticationConverter =
                new ReactiveJwtAuthenticationConverter();
        authenticationConverter.setJwtGrantedAuthoritiesConverter(
                new JwtRoleAuthoritiesConverter(adminProperties.roleClaim()));
        log.info("Configuring edge security: public paths /actuator/health/**, /actuator/info; "
                        + "admin paths require role={} from claim={}; all other exchanges require "
                        + "a valid token",
                adminProperties.role(), adminProperties.roleClaim());
        http
                .csrf(ServerHttpSecurity.CsrfSpec::disable)
                .httpBasic(ServerHttpSecurity.HttpBasicSpec::disable)
                .formLogin(ServerHttpSecurity.FormLoginSpec::disable)
                .authorizeExchange(exchanges -> exchanges
                        .pathMatchers("/actuator/health/**", "/actuator/info").permitAll()
                        .pathMatchers("/api/v1/admin/**")
                        .hasAuthority(adminProperties.requiredAuthority())
                        .anyExchange().authenticated())
                .oauth2ResourceServer(oauth2 -> oauth2.jwt(jwt ->
                        jwt.jwtAuthenticationConverter(authenticationConverter)));
        return http.build();
    }
}
