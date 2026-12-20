package com.vhgintelligence.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.vhgintelligence.auth.support.AuthIntegrationTest;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.test.context.ActiveProfiles;

/** Guards that real SMTP settings can override the local Mailpit transport. */
@ActiveProfiles("dev")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "VHG_SMTP_HOST=smtp.example.test",
        "VHG_SMTP_PORT=587",
        "VHG_SMTP_USERNAME=test-user",
        "VHG_SMTP_AUTH=true",
        "VHG_SMTP_STARTTLS_ENABLE=true",
        "VHG_SMTP_STARTTLS_REQUIRED=true",
        "VHG_SMTP_SSL_ENABLE=false"
})
class MailTransportConfigTest extends AuthIntegrationTest {

    @Autowired
    private JavaMailSender sender;

    @Test
    void devProfileUsesEnvDrivenSmtpAuthAndTls() {
        JavaMailSenderImpl impl = (JavaMailSenderImpl) sender;
        Properties properties = impl.getJavaMailProperties();

        assertThat(impl.getHost()).isEqualTo("smtp.example.test");
        assertThat(impl.getPort()).isEqualTo(587);
        assertThat(impl.getUsername()).isEqualTo("test-user");
        assertThat(properties.getProperty("mail.smtp.auth")).isEqualTo("true");
        assertThat(properties.getProperty("mail.smtp.starttls.enable")).isEqualTo("true");
        assertThat(properties.getProperty("mail.smtp.starttls.required")).isEqualTo("true");
        assertThat(properties.getProperty("mail.smtp.ssl.enable")).isEqualTo("false");
    }
}
