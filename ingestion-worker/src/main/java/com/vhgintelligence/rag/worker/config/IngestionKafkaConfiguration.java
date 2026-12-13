package com.vhgintelligence.rag.worker.config;

import org.apache.kafka.common.TopicPartition;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.support.ExponentialBackOffWithMaxRetries;
import org.springframework.kafka.config.TopicBuilder;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.beans.factory.annotation.Value;
import com.vhgintelligence.rag.worker.listener.InvalidIngestionEventException;
import com.vhgintelligence.rag.worker.service.PermanentIngestionFailureException;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.kafka.listener.RetryListener;
import org.apache.kafka.clients.consumer.ConsumerRecord;

@Configuration
public class IngestionKafkaConfiguration {

    @Bean
    CommonErrorHandler ingestionErrorHandler(KafkaTemplate<Object, Object> kafkaTemplate,
                                             MeterRegistry meterRegistry) {
        DeadLetterPublishingRecoverer recoverer = new DeadLetterPublishingRecoverer(kafkaTemplate,
                (record, failure) -> new TopicPartition(record.topic() + ".DLT", record.partition()));
        DefaultErrorHandler handler = new DefaultErrorHandler(recoverer,
                new ExponentialBackOffWithMaxRetries(3));
        handler.addNotRetryableExceptions(InvalidIngestionEventException.class,
                PermanentIngestionFailureException.class);
        handler.setRetryListeners(new RetryListener() {
            @Override
            public void failedDelivery(ConsumerRecord<?, ?> record, Exception failure,
                                       int deliveryAttempt) {
                Counter.builder("vhg.ingestion.kafka.retries")
                        .tag("topic", record.topic())
                        .register(meterRegistry).increment();
            }

            @Override
            public void recovered(ConsumerRecord<?, ?> record, Exception failure) {
                Counter.builder("vhg.ingestion.kafka.dead_letters")
                        .tag("topic", record.topic())
                        .register(meterRegistry).increment();
            }

            @Override
            public void recoveryFailed(ConsumerRecord<?, ?> record, Exception original,
                                       Exception recoveryFailure) {
                Counter.builder("vhg.ingestion.kafka.dead_letter_failures")
                        .tag("topic", record.topic())
                        .register(meterRegistry).increment();
            }
        });
        return handler;
    }

    @Bean
    NewTopic ingestionDeadLetterTopic(@Value("${vhg.ingestion.topic}") String topic,
                                      @Value("${vhg.ingestion.dlt-partitions:3}") int partitions,
                                      @Value("${vhg.ingestion.dlt-replicas:1}") short replicas) {
        if (partitions < 1 || replicas < 1) {
            throw new IllegalArgumentException("DLT partition and replica counts must be positive");
        }
        return TopicBuilder.name(topic + ".DLT").partitions(partitions).replicas(replicas).build();
    }
}
