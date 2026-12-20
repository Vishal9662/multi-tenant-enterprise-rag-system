package com.vhgintelligence.auth.config;

import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.LoginUrlAuthenticationEntryPoint;
import org.springframework.security.web.util.matcher.MediaTypeRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

/**
 * Two chains: the Authorization Server protocol chain (highest precedence, limited to OAuth2/OIDC
 * endpoints) and the default application chain that serves form login. Everything else denies by
 * default. Health/info are public for probes only.
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

    private static final Logger log = LoggerFactory.getLogger(SecurityConfig.class);

    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE)
    SecurityFilterChain authorizationServerChain(HttpSecurity http) throws Exception {
        log.info("Configuring OAuth2 Authorization Server chain for protocol endpoints");
        http.oauth2AuthorizationServer(server -> {
            http.securityMatcher(server.getEndpointsMatcher());
            server.oidc(Customizer.withDefaults());
        });
        http.authorizeHttpRequests(requests -> requests.anyRequest().authenticated());
        // UserInfo and other OIDC endpoints authenticate bearer tokens issued by this server.
        http.oauth2ResourceServer(resourceServer -> resourceServer.jwt(Customizer.withDefaults()));
        http.exceptionHandling(exceptions -> exceptions.defaultAuthenticationEntryPointFor(
                new LoginUrlAuthenticationEntryPoint("/login"), htmlRequestMatcher()));
        return http.build();
    }

    @Bean
    SecurityFilterChain defaultChain(HttpSecurity http) throws Exception {
        log.info("Configuring auth service default chain: public=[/actuator/health/**,/actuator/info,/login,/error], auth=[/api/v1/auth/me], admin=[/api/v1/auth/admin/** ROLE_vhg-platform-admin]");
        JwtAuthenticationConverter jwtAuth = new JwtAuthenticationConverter();
        jwtAuth.setJwtGrantedAuthoritiesConverter(new JwtRoleAuthoritiesConverter());
        http.csrf(csrf -> csrf.ignoringRequestMatchers("/api/v1/auth/**"));
        http.authorizeHttpRequests(requests -> requests
                .requestMatchers("/actuator/health/**", "/actuator/info", "/login", "/error").permitAll()
                .requestMatchers("/api/v1/auth/invitations/accept").permitAll()
                .requestMatchers("/api/v1/auth/me").authenticated()
                .requestMatchers("/api/v1/auth/admin/**").hasAuthority("ROLE_vhg-platform-admin")
                .anyRequest().denyAll());
        http.formLogin(Customizer.withDefaults());
        http.oauth2ResourceServer(resourceServer -> resourceServer.jwt(jwt -> jwt.jwtAuthenticationConverter(jwtAuth)));
        // API paths must fail closed without a browser-style redirect; only the protocol chain
        // sends interactive HTML requests to /login.
        http.exceptionHandling(exceptions -> exceptions.authenticationEntryPoint(
                new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)));
        return http.build();
    }

    private static RequestMatcher htmlRequestMatcher() {
        MediaTypeRequestMatcher matcher = new MediaTypeRequestMatcher(MediaType.TEXT_HTML);
        matcher.setIgnoredMediaTypes(Set.of(MediaType.ALL));
        return matcher;
    }
}
