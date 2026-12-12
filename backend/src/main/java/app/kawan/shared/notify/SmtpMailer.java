package app.kawan.shared.notify;

import app.kawan.shared.error.SafeThrowables;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

/**
 * Production {@link Mailer} over SMTP ({@code spring.mail.*}). Never logs recipients, subjects or bodies.
 * Tests replace it with a {@code @Primary} recording mailer. Callers must not put wellbeing content, passwords
 * or contact details into mails; links carry tokens only as {@code token=} parameters (see {@link Links}).
 */
@Component
class SmtpMailer implements Mailer {
    private static final Logger log = LoggerFactory.getLogger(SmtpMailer.class);

    private final ObjectProvider<JavaMailSender> sender;
    private final String from;

    SmtpMailer(ObjectProvider<JavaMailSender> sender, @Value("${kawan.mail.from:no-reply@kawan.local}") String from) {
        this.sender = sender;
        this.from = from;
    }

    @Override
    public void send(String to, String subject, String body) {
        JavaMailSender s = sender.getIfAvailable();
        if (s == null) {
            log.warn("No SMTP server configured (spring.mail.host); a mail was dropped");
            return;
        }
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(from);
        message.setTo(to);
        message.setSubject(subject);
        message.setText(body);
        try {
            s.send(message);
        } catch (MailException e) {
            log.error("Sending a mail failed: {}", SafeThrowables.describe(e));
        }
    }
}
