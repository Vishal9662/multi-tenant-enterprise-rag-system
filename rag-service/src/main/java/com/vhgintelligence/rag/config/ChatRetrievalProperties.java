package com.vhgintelligence.rag.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "vhg.chat.retrieval")
public record ChatRetrievalProperties(int topK) {
}
