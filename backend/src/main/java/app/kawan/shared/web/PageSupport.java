package app.kawan.shared.web;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.stereotype.Component;

/**
 * Helpers for Thymeleaf pages, available as {@code kawanPage} in templates (see PageVariables):
 * {@code ${kawanPage.sourceUrl}} (AGPL-3.0 section 13 source offer) and {@code ${kawanPage.date(d)}}
 * (dates as {@code d MMM yyyy} in the page language).
 */
@Component("kawanPage")
public class PageSupport {
    private final String sourceUrl;

    public PageSupport(@Value("${kawan.source-url:https://github.com/danyipavel/kawan}") String sourceUrl) {
        this.sourceUrl = sourceUrl;
    }

    public String getSourceUrl() { return sourceUrl; }

    public String date(LocalDate date) {
        return date == null ? "" : formatDate(date, LocaleContextHolder.getLocale());
    }

    public static String formatDate(LocalDate date, Locale locale) {
        return date.format(DateTimeFormatter.ofPattern("d MMM yyyy", locale));
    }
}
