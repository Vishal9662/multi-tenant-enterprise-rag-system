package com.vhgintelligence.rag.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "vhg.chat.groq")
public record GroqChatProperties(String baseUrl, String apiKey, String model,
                                 int maxCompletionTokens) {
}
