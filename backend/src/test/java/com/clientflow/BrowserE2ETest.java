package com.clientflow;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.*;

import java.io.File;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** React -> Spring -> Postgres in a real browser. Opt in: $env:E2E="1"; .\mvnw.cmd test */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@EnabledIfEnvironmentVariable(named = "E2E", matches = "1")
class BrowserE2ETest {

    @DynamicPropertySource
    static void config(DynamicPropertyRegistry p) throws Exception {
        var pg = EmbeddedPostgres.start();
        String secret = UUID.randomUUID().toString().replace("-", "");
        p.add("DB_URL", () -> "jdbc:postgresql://localhost:" + pg.getPort() + "/postgres");
        p.add("DB_OWNER_USER", () -> "postgres");
        p.add("DB_OWNER_PASSWORD", () -> "postgres");
        p.add("DB_APP_PASSWORD", () -> secret);
        p.add("JWT_SECRET", () -> secret + secret);
        p.add("DEMO_PAYMENTS", () -> "true");
        p.add("COOKIE_SECURE", () -> "false");
    }

    @LocalServerPort int port;

    @Test
    void threePortalsWorkInARealBrowser() throws Exception {
        String npx = System.getProperty("os.name").startsWith("Windows") ? "npx.cmd" : "npx";
        var run = new ProcessBuilder(npx, "playwright", "test").directory(new File("../frontend")).inheritIO();
        run.environment().put("API_URL", "http://127.0.0.1:" + port);
        assertThat(run.start().waitFor()).isZero();
    }
}
