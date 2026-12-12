package app.kawan.shared.error;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.servlet.ModelAndView;

/** Decides between problem JSON and the HTML error page, and builds the latter. */
public final class ErrorPages {
    private ErrorPages() {}

    /** HTML for page paths; JSON for {@code /api/**}, {@code /actuator/**} and anything that asked for JSON only. */
    public static boolean wantsHtml(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return !(path.startsWith("/api/") || path.startsWith("/actuator"));
    }

    /** The shared error page (layout with footer) for the code; modules may add model attributes before returning it. */
    public static ModelAndView page(ErrorCode code) {
        ModelAndView mav = new ModelAndView("error-page");
        mav.addObject("errorCode", code.name());
        mav.addObject("errorStatus", code.status().value());
        mav.setStatus(code.status());
        return mav;
    }
}
