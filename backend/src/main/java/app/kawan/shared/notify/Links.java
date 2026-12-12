package app.kawan.shared.notify;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Absolute links for mails, built from {@code kawan.base-url}. */
@Component
public class Links {
    private final String baseUrl;

    public Links(@Value("${kawan.base-url}") String baseUrl) {
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
    }

    /** {@code <base-url><path>}; {@code path} starts with a slash. */
    public String to(String path) {
        return baseUrl + path;
    }

    /** {@code <base-url><path>?token=<token>} – the only way a token may appear in a mail. */
    public String withToken(String path, String token) {
        return baseUrl + path + "?token=" + token;
    }

    public String baseUrl() { return baseUrl; }
}
