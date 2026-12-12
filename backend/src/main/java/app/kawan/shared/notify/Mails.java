package app.kawan.shared.notify;

import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Sends mails through the {@link Mailer} after the current transaction commits (immediately when there is none),
 * so a rolled-back change never notifies anyone.
 */
@Component
public class Mails {
    private final Mailer mailer;

    public Mails(Mailer mailer) {
        this.mailer = mailer;
    }

    public void sendAfterCommit(String to, String subject, String body) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    mailer.send(to, subject, body);
                }
            });
        } else {
            mailer.send(to, subject, body);
        }
    }
}
