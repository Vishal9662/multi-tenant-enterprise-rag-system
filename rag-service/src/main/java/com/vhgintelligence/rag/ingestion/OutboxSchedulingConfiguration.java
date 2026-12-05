package com.vhgintelligence.rag.ingestion;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "vhg.ingestion.outbox.enabled", havingValue = "true")
class OutboxSchedulingConfiguration {
}
