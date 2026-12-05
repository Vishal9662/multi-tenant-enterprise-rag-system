package com.vhgintelligence.rag.worker.config;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.ExponentialBackOffWithMaxRetries;

@Configuration
public class IngestionKafkaConfiguration {

    private static final Logger log = LoggerFactory.getLogger(IngestionKafkaConfiguration.class);

    @Bean
    CommonErrorHandler ingestionErrorHandler() {
        return new DefaultErrorHandler((ConsumerRecord<?, ?> record, Exception failure) ->
                log.error("Ingestion event exhausted retries: topic={} partition={} offset={} key={}",
                        record.topic(), record.partition(), record.offset(), record.key(), failure),
                new ExponentialBackOffWithMaxRetries(3));
    }
}
