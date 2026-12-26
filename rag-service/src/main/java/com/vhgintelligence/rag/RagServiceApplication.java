package com.vhgintelligence.rag;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import com.vhgintelligence.rag.config.EmbeddingProperties;
import com.vhgintelligence.rag.config.GroqChatProperties;
import com.vhgintelligence.rag.config.ChatRetrievalProperties;
import com.vhgintelligence.rag.config.AdminSecurityProperties;
import com.vhgintelligence.rag.config.AuthServiceClientProperties;
import com.vhgintelligence.rag.config.TenantOffboardingProperties;

@SpringBootApplication
@EnableConfigurationProperties({EmbeddingProperties.class, GroqChatProperties.class,
        ChatRetrievalProperties.class, AdminSecurityProperties.class,
        AuthServiceClientProperties.class, TenantOffboardingProperties.class})
public class RagServiceApplication {
    public static void main(String[] args) {
        SpringApplication.run(RagServiceApplication.class, args);
    }
}
