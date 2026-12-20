package com.vhgintelligence.auth.support;

import com.vhgintelligence.auth.identity.InvitationMailer;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.mail.MailSendException;

/** Test-only mailer: captures messages and can simulate an SMTP failure. */
public class RecordingInvitationMailer implements InvitationMailer {

    private final List<InvitationMail> sent = new CopyOnWriteArrayList<>();
    private volatile boolean fail;

    @Override
    public void send(InvitationMail mail) {
        if (fail) {
            throw new MailSendException("simulated SMTP failure");
        }
        sent.add(mail);
    }

    public List<InvitationMail> sent() {
        return List.copyOf(sent);
    }

    public void failNext() {
        this.fail = true;
    }

    public void reset() {
        sent.clear();
        fail = false;
    }
}
