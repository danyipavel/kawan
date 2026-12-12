package app.kawan.shared.security;

import app.kawan.shared.error.ErrorCode;
import app.kawan.shared.error.ProblemWriter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Turns the HTTP session into the request's {@link AuthUser}: enforces the idle and absolute limits with the
 * injected clock and reloads the account on every request. Not saved back to the session (the session only holds
 * IDs and timestamps). Discreet-channel paths ignore any session.
 */
class SessionAuthenticationFilter extends OncePerRequestFilter {
    static final String PENDING_AUTHORITY = "TOTP_PENDING";

    private final Clock clock;
    private final SessionUserLoader loader;
    private final ProblemWriter problems;

    SessionAuthenticationFilter(Clock clock, SessionUserLoader loader, ProblemWriter problems) {
        this.clock = clock;
        this.loader = loader;
        this.problems = problems;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
        throws ServletException, IOException {
        HttpSession session = AccessRules.ignoresSession(request) ? null : request.getSession(false);
        Object uid = session == null ? null : session.getAttribute(Sessions.USER_ID);
        if (!(uid instanceof UUID userId)) {
            chain.doFilter(request, response);
            return;
        }
        Instant now = clock.instant();
        if (Sessions.expired(session, now)) {
            Sessions.end(request);
            if (AccessRules.isPublic(request)) chain.doFilter(request, response);
            else problems.write(request, response, ErrorCode.SESSION_EXPIRED);
            return;
        }
        UUID tenantId = (UUID) session.getAttribute(Sessions.TENANT_ID);
        int epoch = session.getAttribute(Sessions.EPOCH) instanceof Integer e ? e : -1;
        Optional<AuthUser> user = loader.load(userId, tenantId, epoch);
        if (user.isEmpty()) {
            Sessions.end(request);
            if (AccessRules.isPublic(request)) chain.doFilter(request, response);
            else problems.write(request, response, ErrorCode.UNAUTHENTICATED);
            return;
        }
        session.setAttribute(Sessions.LAST_SEEN, now);
        AuthUser u = user.get();
        List<GrantedAuthority> authorities = new ArrayList<>();
        authorities.add(new SimpleGrantedAuthority(u.enrolmentPending() ? PENDING_AUTHORITY : u.role().authority()));
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(u, null, authorities));
        SecurityContextHolder.setContext(context);
        chain.doFilter(request, response);
    }
}
