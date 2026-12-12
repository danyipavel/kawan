package app.kawan.shared.notify;

/** Sends plain-text emails. Implementations must never log the body. */
public interface Mailer {
    void send(String to, String subject, String body);
}
