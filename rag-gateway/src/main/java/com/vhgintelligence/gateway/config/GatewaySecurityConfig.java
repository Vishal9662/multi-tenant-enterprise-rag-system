package com.vhgintelligence.gateway.config;

import com.vhgintelligence.gateway.bff.BffLogoutHandler;
import java.util.List;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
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
        log.info("Configuring BFF edge security: public paths include auth protocol, /bff/csrf, "
                        + "and invitation acceptance; admin paths require authority={} from claim={} "
                        + "(Bearer claim or OIDC session authority), and the downstream service re-checks the "
                        + "relayed JWT; corsOrigins={}; all other exchanges require a valid session or bearer "
                        + "token; CSRF protects cookie-backed browser writes (Bearer writes exempt); login success returns to uiBaseUrl={}",
                adminProperties.requiredAuthority(), adminProperties.roleClaim(), corsProperties.allowedOrigins(),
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
                        // Only the invitation acceptance endpoint exists in auth-service; every
                        // other auth API path (including unimplemented ones) requires a token.
                        .pathMatchers("/api/v1/auth/invitations/accept").permitAll()
                        .pathMatchers("/api/v1/auth/**").authenticated()
                        // Edge guard: Bearer JWTs map the role claim through JwtRoleAuthoritiesConverter;
                        // OIDC browser sessions receive the same authorities from AdminAwareOidcUserService
                        // at login. The downstream service still re-validates the relayed JWT.
                        .pathMatchers("/api/v1/admin/**").hasAuthority(adminProperties.requiredAuthority())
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

    /**
     * CSRF is required only for writes that rely on the browser's session cookie. A request that
     * carries a Bearer token authenticates via {@code oauth2ResourceServer} instead, so cookie CSRF
     * does not apply; an absent/invalid token is still rejected by the resource-server filter.
     * Custom headers cannot be set by a cross-origin simple request, so this does not weaken the
     * browser defense.
     */
    static ServerWebExchangeMatcher browserWriteMatcher() {
        Set<String> safeMethods = Set.of("GET", "HEAD", "OPTIONS", "TRACE");
        return exchange -> {
            String path = exchange.getRequest().getPath().value();
            String method = exchange.getRequest().getMethod().name();
            boolean browserApi = path.startsWith("/api/") || path.startsWith("/bff/");
            String authorization = exchange.getRequest().getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
            boolean bearerWrite = authorization != null
                    && authorization.regionMatches(true, 0, "Bearer ", 0, "Bearer ".length());
            return browserApi && !safeMethods.contains(method) && !bearerWrite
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
