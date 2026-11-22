package com.vhgintelligence.gateway.web;

import java.time.Duration;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils;
import org.springframework.core.Ordered;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

/**
 * One log line per exchange, with outcome and latency.
 *
 * <p>Deliberately a {@link WebFilter} rather than a gateway {@code GlobalFilter}: a request rejected
 * by Spring Security (401/403) never reaches the gateway filter chain, so edge rejections used to be
 * invisible in the logs. A {@code WebFilter} ordered ahead of Spring Security's chain proxy (order
 * -100) wraps the whole pipeline, which makes every request — accepted, rejected, unrouted, failed —
 * produce exactly one line.
 *
 * <p>Runs at the highest precedence so the measured duration covers everything, including the
 * downstream call. The status is mapped to a level so alerting can key off severity instead of
 * parsing messages. Actuator probes are logged at DEBUG on success to keep the log readable.
 */
@Component
public class RequestLoggingFilter implements WebFilter, Ordered {

    private static final Logger log = LoggerFactory.getLogger(RequestLoggingFilter.class);

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        Instant start = Instant.now();
        String method = exchange.getRequest().getMethod().name();
        String path = exchange.getRequest().getURI().getRawPath();

        return chain.filter(exchange)
                .doOnSuccess(ignored -> logCompleted(exchange, method, path, start, null))
                .doOnError(error -> logCompleted(exchange, method, path, start, error));
    }

    private static void logCompleted(ServerWebExchange exchange, String method, String path,
                                     Instant start, Throwable error) {
        long elapsedMs = Duration.between(start, Instant.now()).toMillis();
        String route = matchedRoute(exchange);
        HttpStatusCode status = exchange.getResponse().getStatusCode();

        if (error != null) {
            log.error("{} {} route={} failed after {} ms: {}", method, path, route, elapsedMs,
                    error.getMessage());
            return;
        }
        if (status == null) {
            log.warn("{} {} route={} completed in {} ms with no response status set",
                    method, path, route, elapsedMs);
            return;
        }
        int code = status.value();
        if (code >= 500) {
            log.error("{} {} route={} -> {} in {} ms", method, path, route, code, elapsedMs);
        } else if (code >= 400) {
            // Includes edge rejections: route is "-" because the request never reached a route.
            log.warn("{} {} route={} -> {} in {} ms", method, path, route, code, elapsedMs);
        } else if (path.startsWith("/actuator")) {
            log.debug("{} {} route={} -> {} in {} ms", method, path, route, code, elapsedMs);
        } else {
            log.info("{} {} route={} -> {} in {} ms", method, path, route, code, elapsedMs);
        }
    }

    /** Read at completion time: the gateway sets the attribute during routing. */
    private static String matchedRoute(ServerWebExchange exchange) {
        Object routeAttribute = exchange.getAttribute(ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR);
        return routeAttribute instanceof Route matched ? matched.getId() : "-";
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE;
    }
}
