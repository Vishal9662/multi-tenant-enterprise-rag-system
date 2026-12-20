package com.vhgintelligence.gateway.bff;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.security.web.server.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/** Public, safe BFF bootstrap endpoint that causes the CSRF cookie to be issued. */
@RestController
@RequestMapping("/bff")
public class BffController {

    private static final Logger log = LoggerFactory.getLogger(BffController.class);

    @GetMapping("/csrf")
    Mono<ResponseEntity<Void>> csrf(ServerWebExchange exchange) {
        Object deferredToken = exchange.getAttribute(CsrfToken.class.getName());
        if (deferredToken instanceof Mono<?> token) {
            return token.then(Mono.fromSupplier(() -> {
                log.debug("Issued BFF CSRF cookie");
                return ResponseEntity.noContent().build();
            }));
        }
        log.warn("BFF CSRF bootstrap request did not receive a CSRF token attribute");
        return Mono.just(ResponseEntity.noContent().build());
    }
}
