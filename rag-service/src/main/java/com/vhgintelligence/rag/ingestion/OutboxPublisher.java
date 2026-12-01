package com.vhgintelligence.rag.ingestion;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "vhg.ingestion.outbox.enabled", havingValue = "true")
public class OutboxPublisher {

    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);
    private static final int BATCH_LIMIT = 25;
    private static final long SEND_TIMEOUT_SECONDS = 30;

    private final JdbcTemplate jdbc;
    private final KafkaTemplate<String, String> kafka;
    private final String topic;

    public OutboxPublisher(JdbcTemplate jdbc,
                           KafkaTemplate<String, String> kafka,
                           @Value("${vhg.ingestion.outbox.topic}") String topic) {
        this.jdbc = jdbc;
        this.kafka = kafka;
        this.topic = topic;
    }

    @Scheduled(fixedDelayString = "${vhg.ingestion.outbox.poll-delay:1000}")
    public void publishPendingEvents() {
        for (int index = 0; index < BATCH_LIMIT; index++) {
            List<OutboxEvent> claimed = jdbc.query("select * from claim_outbox_event()",
                    (rs, rowNum) -> new OutboxEvent(
                            rs.getObject("id", UUID.class),
                            rs.getObject("tenant_id", UUID.class),
                            rs.getObject("document_id", UUID.class),
                            rs.getString("event_type")));
            if (claimed.isEmpty()) {
                return;
            }
            publish(claimed.getFirst());
        }
    }

    private void publish(OutboxEvent event) {
        try {
            if (!"DOCUMENT_STORED".equals(event.eventType())) {
                throw new IllegalArgumentException("Unsupported outbox event type: " + event.eventType());
            }
            String message = "{\"version\":1,\"eventId\":\"" + event.id()
                    + "\",\"tenantId\":\"" + event.tenantId()
                    + "\",\"documentId\":\"" + event.documentId()
                    + "\",\"eventType\":\"DOCUMENT_STORED\"}";
            kafka.send(topic, event.documentId().toString(), message)
                    .get(SEND_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            jdbc.queryForObject("select mark_outbox_published(?)", Boolean.class, event.id());
            log.info("Outbox event published: tenantId={} documentId={} eventId={} eventType={} topic={}",
                    event.tenantId(), event.documentId(), event.id(), event.eventType(), topic);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            deferAndLog(event, ex);
        } catch (Exception ex) {
            deferAndLog(event, ex);
        }
    }

    private void deferAndLog(OutboxEvent event, Exception failure) {
        try {
            jdbc.queryForObject("select defer_outbox_event(?)", Boolean.class, event.id());
        } catch (RuntimeException deferFailure) {
            failure.addSuppressed(deferFailure);
        }
        log.error("Outbox event publication failed; retry scheduled: tenantId={} documentId={} eventId={}",
                event.tenantId(), event.documentId(), event.id(), failure);
    }

    private record OutboxEvent(UUID id, UUID tenantId, UUID documentId, String eventType) {
    }
}
