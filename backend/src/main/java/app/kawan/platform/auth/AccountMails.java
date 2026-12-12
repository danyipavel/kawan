package app.kawan.platform.auth;

import app.kawan.shared.i18n.Languages;
import app.kawan.shared.notify.Links;
import app.kawan.shared.notify.Mails;
import java.util.Locale;
import org.springframework.context.MessageSource;
import org.springframework.stereotype.Component;

/**
 * Account mails (invitation, password reset). They contain a link with the token and nothing else: no password,
 * no other person's data (NFR-003). Texts come from the message bundles in the account's language.
 */
@Component
public class AccountMails {
    private final Mails mails;
    private final Links links;
    private final MessageSource messages;

    public AccountMails(Mails mails, Links links, MessageSource messages) {
        this.mails = mails;
        this.links = links;
        this.messages = messages;
    }

    public void invitation(String to, String language, String token) {
        Locale locale = Locale.forLanguageTag(Languages.orDefault(language));
        String link = links.withToken("/invitation", token);
        mails.sendAfterCommit(to, messages.getMessage("mail.invitation.subject", null, locale),
            messages.getMessage("mail.invitation.body", new Object[] {link}, locale));
    }

    public void passwordReset(String to, String language, String token) {
        Locale locale = Locale.forLanguageTag(Languages.orDefault(language));
        String link = links.withToken("/password-reset", token);
        mails.sendAfterCommit(to, messages.getMessage("mail.reset.subject", null, locale),
            messages.getMessage("mail.reset.body", new Object[] {link}, locale));
    }
}
