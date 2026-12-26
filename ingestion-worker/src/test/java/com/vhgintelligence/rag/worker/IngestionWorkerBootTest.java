package com.vhgintelligence.rag.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

/** Proves the worker context boots with no Flyway, no generated security password, and no DB. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.flyway.enabled=false",
        "spring.kafka.listener.auto-startup=false",
        "management.health.db.enabled=false",
        "management.health.kafka.enabled=false",
        // Boot-only placeholder: no embedding request is made; production still fails closed
        // when the real VHG_EMBEDDING_API_KEY is absent.
        "vhg.embedding.api-key=boot-test-only-not-a-credential"
})
@Import(IngestionWorkerBootTest.NoDatabaseConfig.class)
class IngestionWorkerBootTest {

    @LocalServerPort
    private int port;

    @Autowired
    private ApplicationContext context;

    @TestConfiguration
    static class NoDatabaseConfig {
        @Bean
        DataSource dataSource() {
            return mock(DataSource.class);
        }
    }

    @Test
    void bootsWithoutRunningFlyway() {
        assertThat(context).as("worker context").isNotNull();
        assertThat(context.getBeansOfType(Flyway.class)).isEmpty();
    }

    @Test
    void exposesActuatorWithoutBasicAuth() throws Exception {
        HttpClient client = HttpClient.newHttpClient();
        HttpResponse<String> response = client.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/actuator/info"))
                        .build(),
                HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(200);
    }

    @Test
    void deniesEveryNonActuatorPath() throws Exception {
        HttpClient client = HttpClient.newHttpClient();
        HttpResponse<String> response = client.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/not-exposed"))
                        .build(),
                HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(403);
    }
}
