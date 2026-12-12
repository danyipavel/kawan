package app.kawan.platform.auth;

import app.kawan.shared.security.AuthUser;
import app.kawan.shared.security.CurrentUser;
import app.kawan.shared.security.Sessions;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** {@code /api/v1/auth/**} (contract "Auth"). */
@RestController
@RequestMapping("/api/v1/auth")
class AuthController {
    record LoginBody(String email, String password, String totp) {}
    record CodeBody(String code) {}
    record TokenPasswordBody(String token, String password) {}
    record EmailBody(String email) {}
    record Me(UUID userId, String role, UUID tenantId, List<UUID> locationIds, String language) {}

    private final AuthService auth;

    AuthController(AuthService auth) {
        this.auth = auth;
    }

    @PostMapping("/login")
    AuthService.LoginResult login(@RequestBody(required = false) LoginBody body, HttpServletRequest request) {
        LoginBody b = body == null ? new LoginBody(null, null, null) : body;
        return auth.login(b.email(), b.password(), b.totp(), request);
    }

    @PostMapping("/totp/enrol")
    Map<String, String> enrol() {
        return Map.of("secret", auth.enrol());
    }

    @PostMapping("/totp/confirm")
    Map<String, List<String>> confirm(@RequestBody(required = false) CodeBody body) {
        return Map.of("recoveryCodes", auth.confirm(body == null ? null : body.code()));
    }

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void logout(HttpServletRequest request) {
        Sessions.end(request);
    }

    @GetMapping("/me")
    Me me() {
        AuthUser u = CurrentUser.require();
        return new Me(u.userId(), u.role().name(), u.tenantId(), u.locationIds(), u.language());
    }

    @PostMapping("/invitations/accept")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void acceptInvitation(@RequestBody(required = false) TokenPasswordBody body) {
        TokenPasswordBody b = body == null ? new TokenPasswordBody(null, null) : body;
        auth.acceptInvitation(b.token(), b.password());
    }

    @PostMapping("/password-reset")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void requestReset(@RequestBody(required = false) EmailBody body) {
        auth.requestPasswordReset(body == null ? null : body.email());
    }

    @PostMapping("/password-reset/confirm")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void confirmReset(@RequestBody(required = false) TokenPasswordBody body) {
        TokenPasswordBody b = body == null ? new TokenPasswordBody(null, null) : body;
        auth.confirmPasswordReset(b.token(), b.password());
    }
}
