package com.clientflow;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import org.springframework.boot.SpringApplication;

import java.io.IOException;
import java.nio.file.*;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.List;
import java.util.Properties;

/**
 * Local start without Docker or Supabase: mvnw.cmd spring-boot:test-run
 * First time, to add demo data:           mvnw.cmd spring-boot:test-run "-Dspring-boot.run.arguments=--seed"
 * Runs a private Postgres on port 5440. Data and generated secrets live in backend/.localdb (git-ignored).
 */
public class LocalClientFlow {

    public static void main(String[] args) throws IOException, InterruptedException {
        Path dir = Path.of(".localdb").toAbsolutePath();
        Files.createDirectories(dir);
        Properties secrets = secrets(dir.resolve("secrets.properties"));

        var pg = EmbeddedPostgres.builder().setPort(5440).setDataDirectory(dir.resolve("data"))
                .setCleanDataDirectory(false).start();
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try {
                pg.close();
            } catch (IOException e) {
                System.err.println("Postgres did not stop cleanly: " + e.getMessage());
            }
        }));

        // Not pg.getJdbcUrl(): it embeds user=postgres, which would bypass RLS.
        System.setProperty("DB_URL", "jdbc:postgresql://localhost:" + pg.getPort() + "/postgres");
        System.setProperty("DB_OWNER_USER", "postgres");
        System.setProperty("DB_OWNER_PASSWORD", "postgres");
        System.setProperty("COOKIE_SECURE", "false"); // localhost has no HTTPS
        System.setProperty("DEMO_PAYMENTS", "true"); // ignored once Razorpay keys are set
        secrets.forEach((key, value) -> System.setProperty(key.toString(), value.toString()));
        var app = SpringApplication.run(ClientFlowApplication.class, args);
        if (List.of(args).contains("--seed")) { // one-time: add demo data, then exit
            int code = new ProcessBuilder("node", "../scripts/seed-demo.mjs").inheritIO().start().waitFor();
            app.close();
            System.exit(code);
        }
    }

    private static Properties secrets(Path file) throws IOException {
        var p = new Properties();
        if (Files.exists(file)) {
            try (var in = Files.newInputStream(file)) {
                p.load(in);
            }
        } else {
            p.setProperty("JWT_SECRET", random(32));
            p.setProperty("DB_APP_PASSWORD", random(24));
            try (var out = Files.newOutputStream(file)) {
                p.store(out, "Local only. Never commit.");
            }
        }
        return p;
    }

    private static String random(int bytes) {
        byte[] b = new byte[bytes];
        new SecureRandom().nextBytes(b);
        return HexFormat.of().formatHex(b);
    }
}
