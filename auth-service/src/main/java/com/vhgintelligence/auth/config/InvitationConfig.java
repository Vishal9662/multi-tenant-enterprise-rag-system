package com.vhgintelligence.auth.config;

import com.vhgintelligence.auth.identity.InvitationMailer;
import com.vhgintelligence.auth.identity.SmtpInvitationMailer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mail.javamail.JavaMailSender;

/**
 * Wires invitation delivery. A deployment without SMTP has no mailer bean and therefore cannot
 * start: invitations must never be silently accepted without delivery.
 */
@Configuration
@EnableConfigurationProperties(InvitationProperties.class)
public class InvitationConfig {

    private static final Logger log = LoggerFactory.getLogger(InvitationConfig.class);

    @Bean
    @ConditionalOnProperty(prefix = "spring.mail", name = "host")
    InvitationMailer smtpInvitationMailer(JavaMailSender sender, InvitationProperties properties) {
        if (properties.from() == null || properties.from().isBlank()) {
            throw new IllegalStateException("vhg.auth.invitation.from must be configured");
        }
        log.info("Configured SMTP invitation delivery: ttl={}", properties.ttl());
        return new SmtpInvitationMailer(sender, properties.from());
    }
}
