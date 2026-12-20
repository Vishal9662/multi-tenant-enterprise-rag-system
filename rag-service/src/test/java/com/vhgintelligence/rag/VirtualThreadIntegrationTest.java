package com.vhgintelligence.rag;

import static org.assertj.core.api.Assertions.assertThat;

import com.vhgintelligence.rag.support.PostgresBackedTest;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Proves virtual threads are actually in effect (ADR-0005): a real Tomcat request must be
 * dispatched on a virtual thread, not a platform thread.
 *
 * <p>Uses a real server on a random port because {@code MockMvc} runs on the test thread and would
 * never exercise the container's request executor — the property could be silently ineffective and
 * a {@code MockMvc} test would still pass.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "vhg.security.jwt.secret=vhg-virtual-thread-test-secret-0123456789",
                "vhg.security.jwt.issuer=https://issuer.test",
                "vhg.security.jwt.audience=vhg-intelligence-api"})
@Import(VirtualThreadIntegrationTest.ThreadProbeConfiguration.class)
class VirtualThreadIntegrationTest extends PostgresBackedTest {

    @LocalServerPort
    private int port;

    @Autowired
    private ThreadProbeFilter threadProbeFilter;

    @Test
    void servesRequestsOnVirtualThreads() throws Exception {
        HttpResponse<String> response = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/actuator/health"))
                        .GET().build(),
                HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(threadProbeFilter.sawVirtualThread)
                .as("Tomcat should dispatch the request on a virtual thread")
                .isTrue();
    }

    @TestConfiguration
    static class ThreadProbeConfiguration {

        @Bean
        ThreadProbeFilter threadProbeFilter() {
            return new ThreadProbeFilter();
        }
    }

    /** Records, per request, whether the thread handling it was virtual. */
    static final class ThreadProbeFilter extends OncePerRequestFilter {

        private final AtomicBoolean sawVirtualThread = new AtomicBoolean();

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                        FilterChain filterChain) throws ServletException, IOException {
            sawVirtualThread.set(Thread.currentThread().isVirtual());
            filterChain.doFilter(request, response);
        }
    }
}
