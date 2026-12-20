package com.vhgintelligence.gateway.config;

import com.vhgintelligence.gateway.bff.BffLogoutHandler;
import java.util.List;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.oauth2.client.web.server.ServerOAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.server.resource.authentication.ReactiveJwtAuthenticationConverter;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.authentication.HttpStatusServerEntryPoint;
import org.springframework.security.web.server.authentication.RedirectServerAuthenticationSuccessHandler;
import org.springframework.security.web.server.savedrequest.NoOpServerRequestCache;
import org.springframework.security.web.server.csrf.ServerCsrfTokenRepository;
import org.springframework.security.web.server.csrf.ServerCsrfTokenRequestAttributeHandler;
import org.springframework.security.web.server.util.matcher.ServerWebExchangeMatcher;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.reactive.CorsConfigurationSource;
import org.springframework.web.cors.reactive.UrlBasedCorsConfigurationSource;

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
                                                  AdminSecurityProperties adminProperties,
                                                  GatewayCorsProperties corsProperties,
                                                  GatewayBffProperties bffProperties,
                                                  ServerCsrfTokenRepository csrfTokenRepository,
                                                  ServerOAuth2AuthorizedClientRepository authorizedClientRepository,
                                                  BffLogoutHandler bffLogoutHandler) {
        ReactiveJwtAuthenticationConverter authenticationConverter =
                new ReactiveJwtAuthenticationConverter();
        RedirectServerAuthenticationSuccessHandler loginSuccessHandler =
                new RedirectServerAuthenticationSuccessHandler(bffProperties.uiBaseUrl());
        loginSuccessHandler.setRequestCache(NoOpServerRequestCache.getInstance());
        authenticationConverter.setJwtGrantedAuthoritiesConverter(
                new JwtRoleAuthoritiesConverter(adminProperties.roleClaim()));
        log.info("Configuring BFF edge security: public paths include auth protocol and /bff/csrf; "
                        + "admin paths require authentication and the downstream service re-checks role={} "
                        + "from claim={}; corsOrigins={}; all other exchanges require a valid session or bearer "
                        + "token; CSRF protects browser API writes; login success returns to uiBaseUrl={}",
                adminProperties.role(), adminProperties.roleClaim(), corsProperties.allowedOrigins(),
                bffProperties.uiBaseUrl());
        http
                .cors(cors -> cors.configurationSource(corsConfigurationSource(corsProperties)))
                .csrf(csrf -> csrf
                        .csrfTokenRepository(csrfTokenRepository)
                        .csrfTokenRequestHandler(new ServerCsrfTokenRequestAttributeHandler())
                        .requireCsrfProtectionMatcher(browserWriteMatcher()))
                .httpBasic(ServerHttpSecurity.HttpBasicSpec::disable)
                .formLogin(ServerHttpSecurity.FormLoginSpec::disable)
                .authorizeExchange(exchanges -> exchanges
                        .pathMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        .pathMatchers("/actuator/health/**", "/actuator/info").permitAll()
                        .pathMatchers("/.well-known/openid-configuration", "/oauth2/**", "/userinfo").permitAll()
                        .pathMatchers("/login", "/login/oauth2/code/**", "/oauth2/authorization/**", "/bff/csrf").permitAll()
                        .pathMatchers("/api/v1/auth/register", "/api/v1/auth/forgot-password", "/api/v1/auth/reset-password", "/api/v1/auth/logout", "/api/v1/auth/invitations/accept").permitAll()
                        .pathMatchers("/api/v1/auth/**").authenticated()
                        // The downstream admin service enforces the same role against the relayed VHG JWT.
                        // OAuth2 browser sessions do not expose access-token claims as Spring authorities.
                        .pathMatchers("/api/v1/admin/**").authenticated()
                        .anyExchange().authenticated())
                .exceptionHandling(exceptions -> exceptions.authenticationEntryPoint(
                        new HttpStatusServerEntryPoint(HttpStatus.UNAUTHORIZED)))
                .oauth2Login(login -> login
                        .authorizedClientRepository(authorizedClientRepository)
                        .authenticationSuccessHandler(loginSuccessHandler))
                .oauth2Client(client -> client.authorizedClientRepository(authorizedClientRepository))
                .logout(logout -> logout
                        .logoutUrl("/bff/logout")
                        .logoutHandler(handlers -> handlers.add(0, bffLogoutHandler))
                        .logoutSuccessHandler((exchange, authentication) -> {
                            exchange.getExchange().getResponse().setStatusCode(HttpStatus.NO_CONTENT);
                            return exchange.getExchange().getResponse().setComplete();
                        }))
                .oauth2ResourceServer(oauth2 -> oauth2.jwt(jwt ->
                        jwt.jwtAuthenticationConverter(authenticationConverter)));
        return http.build();
    }

    static ServerWebExchangeMatcher browserWriteMatcher() {
        Set<String> safeMethods = Set.of("GET", "HEAD", "OPTIONS", "TRACE");
        return exchange -> {
            String path = exchange.getRequest().getPath().value();
            String method = exchange.getRequest().getMethod().name();
            boolean browserApi = path.startsWith("/api/") || path.startsWith("/bff/");
            return browserApi && !safeMethods.contains(method)
                    ? ServerWebExchangeMatcher.MatchResult.match()
                    : ServerWebExchangeMatcher.MatchResult.notMatch();
        };
    }

    @Bean
    CorsConfigurationSource corsConfigurationSource(GatewayCorsProperties properties) {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOrigins(List.copyOf(properties.allowedOrigins()));
        config.setAllowedMethods(List.copyOf(properties.allowedMethods()));
        config.setAllowedHeaders(List.copyOf(properties.allowedHeaders()));
        config.setAllowCredentials(properties.allowCredentials());
        config.setMaxAge(properties.maxAge());
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }
}
