package com.vhgintelligence.auth.identity;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;

/** SMTP implementation used whenever the deployment supplies spring.mail.host. */
public class SmtpInvitationMailer implements InvitationMailer {

    private static final Logger log = LoggerFactory.getLogger(SmtpInvitationMailer.class);
    private final JavaMailSender sender;
    private final String from;

    public SmtpInvitationMailer(JavaMailSender sender, String from) {
        this.sender = sender;
        this.from = from;
    }

    @Override
    public void send(InvitationMail mail) {
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(from);
        message.setTo(mail.toEmail());
        message.setSubject("VHG Intelligence invitation");
        message.setText("You have been invited to VHG Intelligence.\n\n"
                + "Accept the invitation before " + mail.expiresAt() + ":\n"
                + mail.url() + "\n\n"
                + "If you did not expect this invitation, you can ignore this message.\n");
        try {
            sender.send(message);
            log.info("Invitation email sent: invitationId={} tenantId={} expiresAt={}",
                    mail.invitationId(), mail.tenantId(), mail.expiresAt());
        } catch (MailException exception) {
            // Do not log the exception message: mail adapters can include the rendered message.
            log.warn("Invitation email failed: invitationId={} tenantId={} errorType={}",
                    mail.invitationId(), mail.tenantId(), exception.getClass().getSimpleName());
            throw exception;
        }
    }
}
