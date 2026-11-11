package com.contexthub.gateway.web;

import java.time.Duration;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils;
import org.springframework.core.Ordered;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * One log line per proxied request, with outcome and latency.
 *
 * <p>Runs at the highest precedence so the measured duration covers the whole gateway pipeline,
 * including the downstream call. Status is mapped to a level so alerting can key off severity
 * instead of parsing messages.
 *
 * <p>Limitation worth knowing: requests rejected by Spring Security (401/403) never reach the
 * gateway filter chain, so they do not appear here. Security's own logging covers those.
 */
@Component
public class RequestLoggingFilter implements GlobalFilter, Ordered {

    private static final Logger log = LoggerFactory.getLogger(RequestLoggingFilter.class);

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        Instant start = Instant.now();
        String method = exchange.getRequest().getMethod().name();
        String path = exchange.getRequest().getURI().getRawPath();
        Object routeAttribute = exchange.getAttribute(ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR);
        String route = routeAttribute instanceof Route matchedRoute ? matchedRoute.getId() : "-";

        return chain.filter(exchange)
                .doOnSuccess(ignored -> logCompleted(exchange, method, path, route, start, null))
                .doOnError(error -> logCompleted(exchange, method, path, route, start, error));
    }

    private static void logCompleted(ServerWebExchange exchange, String method, String path,
                                     String route, Instant start, Throwable error) {
        long elapsedMs = Duration.between(start, Instant.now()).toMillis();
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
            log.warn("{} {} route={} -> {} in {} ms", method, path, route, code, elapsedMs);
        } else {
            log.info("{} {} route={} -> {} in {} ms", method, path, route, code, elapsedMs);
        }
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE;
    }
}
