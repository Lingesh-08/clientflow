package com.clientflow.auth;

import com.clientflow.web.ApiException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;

@Component
public class Passwords {
    private final PasswordEncoder encoder;
    private final String dummyHash;

    Passwords(PasswordEncoder encoder) {
        this.encoder = encoder;
        this.dummyHash = encoder.encode("no-such-user-placeholder");
    }

    public String hash(String password) {
        if (!fitsBcrypt(password)) throw ApiException.badRequest("Password is too long");
        return encoder.encode(password);
    }

    /** A missing user costs the same time as a wrong password, so emails can't be discovered. */
    boolean matches(String password, String hash) {
        boolean valid = fitsBcrypt(password);
        return encoder.matches(valid ? password : "too-long", hash == null ? dummyHash : hash) && valid && hash != null;
    }

    private static boolean fitsBcrypt(String password) {
        return password.getBytes(StandardCharsets.UTF_8).length <= 72;
    }
}
