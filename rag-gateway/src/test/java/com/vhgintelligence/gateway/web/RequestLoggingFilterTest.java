package com.vhgintelligence.gateway.web;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

/**
 * Edge rejections must be visible: Spring Security answers 401/403 before the gateway route chain,
 * which is why this logger is a {@link org.springframework.web.server.WebFilter} rather than a
 * gateway {@code GlobalFilter}.
 */
class RequestLoggingFilterTest {

    private final RequestLoggingFilter filter = new RequestLoggingFilter();

    private final Logger logger = (Logger) LoggerFactory.getLogger(RequestLoggingFilter.class);
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

    private Level originalLevel;

    @BeforeEach
    void attachAppender() {
        originalLevel = logger.getLevel();
        // The appender only sees events the logger lets through; DEBUG must be enabled explicitly.
        logger.setLevel(Level.DEBUG);
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void detachAppender() {
        logger.detachAppender(appender);
        appender.stop();
        logger.setLevel(originalLevel);
    }

    @Test
    void logsARejectedRequestThatNeverReachedARoute() {
        MockServerWebExchange exchange = exchange("/api/v1/rag/chat");

        filter.filter(exchange, statusOnly(HttpStatus.UNAUTHORIZED)).block(Duration.ofSeconds(5));

        ILoggingEvent event = singleEvent();
        assertThat(event.getLevel()).isEqualTo(Level.WARN);
        assertThat(event.getFormattedMessage())
                .contains("GET /api/v1/rag/chat")
                .contains("route=-")
                .contains("-> 401");
    }

    @Test
    void logsASuccessfulRoutedRequestWithTheRouteId() {
        MockServerWebExchange exchange = exchange("/api/v1/rag/chat");
        exchange.getAttributes().put(ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR, route());

        filter.filter(exchange, statusOnly(HttpStatus.OK)).block(Duration.ofSeconds(5));

        ILoggingEvent event = singleEvent();
        assertThat(event.getLevel()).isEqualTo(Level.INFO);
        assertThat(event.getFormattedMessage())
                .contains("route=rag-api")
                .contains("-> 200");
    }

    @Test
    void logsActuatorProbesAtDebugToAvoidNoise() {
        MockServerWebExchange exchange = exchange("/actuator/health");

        filter.filter(exchange, statusOnly(HttpStatus.OK)).block(Duration.ofSeconds(5));

        assertThat(singleEvent().getLevel()).isEqualTo(Level.DEBUG);
    }

    @Test
    void logsServerFaultsAtError() {
        MockServerWebExchange exchange = exchange("/api/v1/rag/chat");

        filter.filter(exchange, failed())
                .onErrorResume(error -> Mono.empty())
                .block(Duration.ofSeconds(5));

        ILoggingEvent event = singleEvent();
        assertThat(event.getLevel()).isEqualTo(Level.ERROR);
        assertThat(event.getFormattedMessage()).contains("upstream unavailable");
    }

    private static MockServerWebExchange exchange(String path) {
        return MockServerWebExchange.from(MockServerHttpRequest.get(path).build());
    }

    private static Route route() {
        return Route.async()
                .id("rag-api")
                .uri(URI.create("http://localhost:8081"))
                .predicate(exchange -> true)
                .build();
    }

    private static WebFilterChain statusOnly(HttpStatus status) {
        return exchange -> {
            exchange.getResponse().setStatusCode(status);
            return exchange.getResponse().setComplete();
        };
    }

    private static WebFilterChain failed() {
        return exchange -> Mono.error(new IllegalStateException("upstream unavailable"));
    }

    private ILoggingEvent singleEvent() {
        List<ILoggingEvent> events = List.copyOf(appender.list);
        assertThat(events).as("exactly one line per exchange").hasSize(1);
        return events.getFirst();
    }
}
