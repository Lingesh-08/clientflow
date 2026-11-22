package com.clientflow.auth;

import com.clientflow.invite.InviteTokens;
import com.clientflow.web.ApiException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/** Public: the token is the credential. It travels in POST bodies, never in a URL the server could log. */
@RestController
@RequestMapping("/api/auth/invite")
class InviteAcceptController {
    record Lookup(@NotBlank @Size(max = 100) String token) {}

    record Accept(@NotBlank @Size(max = 100) String token, @NotBlank @Size(min = 10, max = 72) String password) {}

    record Preview(String email, String name, String role, String agency, String workspace) {}

    private final JdbcTemplate jdbc;
    private final Passwords passwords;
    private final SessionService sessions;

    InviteAcceptController(JdbcTemplate jdbc, Passwords passwords, SessionService sessions) {
        this.jdbc = jdbc;
        this.passwords = passwords;
        this.sessions = sessions;
    }

    @PostMapping("/preview")
    public Preview preview(@Valid @RequestBody Lookup in) {
        return find(InviteTokens.hash(in.token()));
    }

    @PostMapping("/accept")
    public ResponseEntity<Void> accept(@Valid @RequestBody Accept in) {
        String hash = InviteTokens.hash(in.token());
        find(hash); // cheap check first, so junk tokens cannot make us run BCrypt
        UUID user = UUID.randomUUID();
        // One statement, so claim + user + audit are atomic.
        UUID tenant = jdbc.queryForObject("SELECT clientflow.accept_invite(?, ?, ?)", UUID.class,
                hash, user, passwords.hash(in.password()));
        if (tenant == null) throw ApiException.gone();
        return ResponseEntity.status(HttpStatus.CREATED)
                .header(HttpHeaders.SET_COOKIE, sessions.start(tenant, user).toString()).build();
    }

    private Preview find(String hash) {
        return jdbc.query("SELECT * FROM clientflow.invite_preview(?)",
                        (r, i) -> new Preview(r.getString(1), r.getString(2), r.getString(3), r.getString(4), r.getString(5)), hash)
                .stream().findFirst().orElseThrow(ApiException::gone);
    }
}
