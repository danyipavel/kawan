package app.kawan.shared.i18n;

import app.kawan.shared.security.AccessRules;
import app.kawan.shared.security.CurrentUser;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Locale;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.LocaleResolver;

/**
 * Page language: the {@code ?lang=} switcher, else (on non-public pages) the logged-in user's chosen language,
 * else {@code Accept-Language} by q-value, else {@code en}.
 */
@Component("localeResolver")
public class KawanLocaleResolver implements LocaleResolver {
    public static final String LANG_PARAM = "lang";

    @Override
    public Locale resolveLocale(HttpServletRequest request) {
        return Locale.forLanguageTag(resolveLanguage(request));
    }

    public static String resolveLanguage(HttpServletRequest request) {
        String param = request.getParameter(LANG_PARAM);
        if (Languages.isSupported(param)) return Languages.orDefault(param);
        if (!AccessRules.isPublic(request)) {
            var user = CurrentUser.get();
            if (user.isPresent()) return Languages.orDefault(user.get().language());
        }
        return Languages.negotiate(request.getHeader("Accept-Language"));
    }

    @Override
    public void setLocale(HttpServletRequest request, HttpServletResponse response, Locale locale) {
        throw new UnsupportedOperationException("use the lang parameter");
    }
}
