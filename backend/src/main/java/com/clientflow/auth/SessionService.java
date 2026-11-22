package com.clientflow.auth;

import com.clientflow.AppProperties;
import com.clientflow.team.*;
import com.clientflow.tenancy.TenantContext;
import com.clientflow.tenancy.TenantContext.Scope;
import com.nimbusds.jose.jwk.source.ImmutableSecret;
import org.springframework.http.ResponseCookie;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.stereotype.Service;

import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Service
class SessionService {
    static final String COOKIE = "clientflow_session";

    private final JwtEncoder encoder;
    private final NimbusJwtDecoder decoder;
    private final UserRepository users;
    private final AppProperties props;

    SessionService(UserRepository users, AppProperties props) {
        var key = new SecretKeySpec(props.jwtSecret().getBytes(StandardCharsets.UTF_8), "HmacSHA256");
        this.encoder = new NimbusJwtEncoder(new ImmutableSecret<>(key));
        this.decoder = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();
        this.users = users;
        this.props = props;
    }

    ResponseCookie start(UUID tenantId, UUID userId) {
        Instant now = Instant.now();
        var ttl = Duration.ofHours(props.sessionHours());
        var claims = JwtClaimsSet.builder().subject(userId.toString()).claim("tid", tenantId.toString())
                .issuedAt(now).expiresAt(now.plus(ttl)).build();
        var header = JwsHeader.with(MacAlgorithm.HS256).build();
        return cookie(encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue(), ttl);
    }

    ResponseCookie end() {
        return cookie("", Duration.ZERO);
    }

    private ResponseCookie cookie(String value, Duration ttl) {
        return ResponseCookie.from(COOKIE, value).httpOnly(true).secure(props.cookieSecure())
                .sameSite("Strict").path("/api").maxAge(ttl).build();
    }

    /**
     * The token says who you are. Role and client are read from the database on every request,
     * so deactivating someone takes effect immediately.
     */
    Optional<Scope> resolve(String token) {
        UUID tenant, user;
        try {
            Jwt jwt = decoder.decode(token);
            if (jwt.getExpiresAt() == null) return Optional.empty();
            tenant = UUID.fromString(jwt.getClaimAsString("tid"));
            user = UUID.fromString(jwt.getSubject());
        } catch (JwtException | IllegalArgumentException | NullPointerException e) {
            return Optional.empty();
        }
        return TenantContext.callAs(Scope.auth(tenant), () -> users.findById(user))
                .filter(AppUser::isActive)
                .map(u -> new Scope(tenant, u.getId(), u.getRole().name(), u.getClientId()));
    }
}
