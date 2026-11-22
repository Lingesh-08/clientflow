package com.clientflow.auth;

import com.clientflow.team.*;
import com.clientflow.tenancy.TenantContext;
import com.clientflow.web.ApiException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.Locale;
import java.util.UUID;

@RestController
@RequestMapping("/api/auth")
class AuthController {
    record Register(@NotBlank @Size(max = 120) String agencyName,
                    @NotNull @Pattern(regexp = "[a-z0-9][a-z0-9-]{2,39}", message = "needs 3-40 lowercase letters, numbers or hyphens") String workspace,
                    @NotNull @Pattern(regexp = "0[1-9]|[12][0-9]|3[0-8]|97", message = "must be a GST state code") String stateCode,
                    @NotBlank @Size(max = 120) String name,
                    @NotBlank @Email @Size(max = 254) String email,
                    @NotBlank @Size(min = 10, max = 72) String password) {}

    record Login(@NotBlank @Size(max = 40) String workspace,
                 @NotBlank @Size(max = 254) String email,
                 @NotBlank @Size(max = 200) String password) {}

    record Me(UUID id, String name, String email, Role role, String agency, String workspace) {}

    private final AuthService auth;
    private final SessionService sessions;
    private final LoginRateLimiter limiter;
    private final UserRepository users;
    private final JdbcTemplate jdbc;

    AuthController(AuthService auth, SessionService sessions, LoginRateLimiter limiter, UserRepository users, JdbcTemplate jdbc) {
        this.auth = auth;
        this.sessions = sessions;
        this.limiter = limiter;
        this.users = users;
        this.jdbc = jdbc;
    }

    @PostMapping("/register")
    public ResponseEntity<Void> register(@Valid @RequestBody Register body) {
        var id = auth.register(body);
        return withCookie(HttpStatus.CREATED, sessions.start(id.tenantId(), id.userId()));
    }

    @PostMapping("/login")
    public ResponseEntity<Void> login(@Valid @RequestBody Login body) {
        String workspace = body.workspace().trim().toLowerCase(Locale.ROOT);
        String email = body.email().trim().toLowerCase(Locale.ROOT);
        limiter.take(workspace + ":" + email);
        var id = auth.login(workspace, email, body.password()).orElseThrow(
                () -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Wrong workspace, email or password"));
        return withCookie(HttpStatus.NO_CONTENT, sessions.start(id.tenantId(), id.userId()));
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout() {
        return withCookie(HttpStatus.NO_CONTENT, sessions.end());
    }

    @GetMapping("/me")
    @Transactional(readOnly = true)
    public Me me() {
        var u = users.findById(TenantContext.current().userId()).orElseThrow(ApiException::notFound);
        return jdbc.queryForObject("SELECT name, slug FROM clientflow.tenants", (r, i) ->
                new Me(u.getId(), u.getName(), u.getEmail(), u.getRole(), r.getString(1), r.getString(2)));
    }

    private static ResponseEntity<Void> withCookie(HttpStatus status, ResponseCookie cookie) {
        return ResponseEntity.status(status).header(HttpHeaders.SET_COOKIE, cookie.toString()).build();
    }
}
