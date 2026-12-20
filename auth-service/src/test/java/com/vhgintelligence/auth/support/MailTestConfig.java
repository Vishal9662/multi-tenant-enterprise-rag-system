package com.vhgintelligence.auth.support;

import com.vhgintelligence.auth.identity.InvitationMailer;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** Supplies a recording mailer to integration tests; production always uses SMTP. */
@TestConfiguration
public class MailTestConfig {

    @Bean
    @Primary
    InvitationMailer invitationMailer() {
        return new RecordingInvitationMailer();
    }
}
