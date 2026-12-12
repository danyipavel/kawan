package app.kawan.shared.security;

import app.kawan.shared.error.ErrorCode;
import app.kawan.shared.error.ProblemWriter;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.authorization.AuthorizationManagers;
import org.springframework.security.authorization.AuthorityAuthorizationManager;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.header.writers.StaticHeadersWriter;
import org.springframework.security.web.savedrequest.NullRequestCache;

/**
 * HttpSession-based security (REQ-PLT-002/003, NFR-004). Authorisation is declared in {@link AccessRules};
 * every refusal is written as problem JSON by {@link ProblemWriter}.
 */
@Configuration
class SecurityConfig {
    static final String CSP = "default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data:; "
        + "frame-ancestors 'none'; form-action 'self'; base-uri 'none'";
    static final String HSTS = "max-age=31536000; includeSubDomains";

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, Clock clock, SessionUserLoader loader, ProblemWriter problems,
                                           @Value("${server.servlet.session.cookie.secure:true}") boolean secureCookies)
        throws Exception {
        CookieCsrfTokenRepository csrfRepository = CookieCsrfTokenRepository.withHttpOnlyFalse();
        csrfRepository.setCookieCustomizer(c -> c.secure(secureCookies).sameSite("Lax"));

        http
            .securityContext(sc -> sc.securityContextRepository(new RequestAttributeSecurityContextRepository()))
            .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.NEVER))
            .requestCache(rc -> rc.requestCache(new NullRequestCache()))
            .formLogin(AbstractHttpConfigurer::disable)
            .httpBasic(AbstractHttpConfigurer::disable)
            .logout(AbstractHttpConfigurer::disable)
            .rememberMe(AbstractHttpConfigurer::disable)
            .csrf(csrf -> csrf
                .csrfTokenRepository(csrfRepository)
                .csrfTokenRequestHandler(new CsrfTokenRequestAttributeHandler())
                .ignoringRequestMatchers(AccessRules::ignoresSession))
            .headers(h -> h
                .contentSecurityPolicy(csp -> csp.policyDirectives(CSP))
                .httpStrictTransportSecurity(hsts -> hsts.disable())
                .addHeaderWriter((request, response) -> {
                    if (request.isSecure()) response.setHeader("Strict-Transport-Security", HSTS);
                })
                .addHeaderWriter(new StaticHeadersWriter("Referrer-Policy", "no-referrer"))
                .frameOptions(f -> f.deny())
                .contentTypeOptions(c -> { }))
            .addFilterAfter(new SessionAuthenticationFilter(clock, loader, problems), SecurityContextHolderFilter.class)
            .exceptionHandling(e -> e
                .authenticationEntryPoint(entryPoint(problems))
                .accessDeniedHandler(accessDeniedHandler(problems)))
            .authorizeHttpRequests(auth -> {
                for (AccessRules.Rule rule : AccessRules.rules()) {
                    auth.requestMatchers(rule.matcher()).access(manager(rule.access()));
                }
                auth.anyRequest().denyAll();
            });
        return http.build();
    }

    private static AuthorizationManager<RequestAuthorizationContext> manager(AccessRules.Access access) {
        return switch (access) {
            case PUBLIC -> (auth, ctx) -> new org.springframework.security.authorization.AuthorizationDecision(true);
            case ANY_SESSION -> AuthorizationManagers.anyOf(
                AuthorityAuthorizationManager.hasAuthority(SessionAuthenticationFilter.PENDING_AUTHORITY),
                AuthorityAuthorizationManager.hasAnyRole("MEMBER", "STAFF", "ADMIN", "PLATFORM_ADMIN"));
            case ANY_ROLE -> AuthorityAuthorizationManager.hasAnyRole("MEMBER", "STAFF", "ADMIN", "PLATFORM_ADMIN");
            case MEMBER -> AuthorityAuthorizationManager.hasRole("MEMBER");
            case MEMBER_STAFF_ADMIN -> AuthorityAuthorizationManager.hasAnyRole("MEMBER", "STAFF", "ADMIN");
            case STAFF_ADMIN -> AuthorityAuthorizationManager.hasAnyRole("STAFF", "ADMIN");
            case ADMIN -> AuthorityAuthorizationManager.hasRole("ADMIN");
            case PLATFORM_ADMIN -> AuthorityAuthorizationManager.hasRole("PLATFORM_ADMIN");
        };
    }

    /** No (valid) session: 401 on declared paths, 403 on undeclared ones (deny by default). */
    private static AuthenticationEntryPoint entryPoint(ProblemWriter problems) {
        return (request, response, ex) ->
            problems.write(request, response, AccessRules.isDeclared(request) ? ErrorCode.UNAUTHENTICATED : ErrorCode.FORBIDDEN);
    }

    private static AccessDeniedHandler accessDeniedHandler(ProblemWriter problems) {
        return (request, response, ex) -> problems.write(request, response, deniedCode(request, ex));
    }

    private static ErrorCode deniedCode(HttpServletRequest request, Exception ex) {
        if (ex instanceof CsrfException) return ErrorCode.FORBIDDEN;
        AuthUser user = CurrentUser.get().orElse(null);
        if (user == null) return ErrorCode.FORBIDDEN;
        if (user.enrolmentPending()) return ErrorCode.TOTP_ENROLMENT_REQUIRED;
        if (user.role() == Role.PLATFORM_ADMIN && AccessRules.isTenantData(request)) return ErrorCode.NOT_FOUND;
        return ErrorCode.FORBIDDEN;
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }
}
