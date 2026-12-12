package app.kawan.support;

import app.kawan.shared.notify.Mailer;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class RecordingMailer implements Mailer {
    public record Mail(String to, String subject, String body) {}
    private final List<Mail> outbox = new CopyOnWriteArrayList<>();

    @Override public void send(String to, String subject, String body) { outbox.add(new Mail(to, subject, body)); }

    public List<Mail> to(String address) {
        return outbox.stream().filter(m -> m.to().equalsIgnoreCase(address)).toList();
    }
    public List<Mail> all() { return List.copyOf(outbox); }
    public void clear() { outbox.clear(); }

    /** Extracts the value of a token=... parameter from the latest mail to the address. */
    public String latestToken(String address) {
        List<Mail> mails = to(address);
        if (mails.isEmpty()) throw new AssertionError("no mail to " + address);
        Matcher m = Pattern.compile("token=([A-Za-z0-9_-]+)").matcher(mails.get(mails.size() - 1).body());
        if (!m.find()) throw new AssertionError("no token in mail to " + address);
        return m.group(1);
    }
}
