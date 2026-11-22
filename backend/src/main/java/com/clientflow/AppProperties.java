package com.clientflow;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app")
public record AppProperties(String jwtSecret, int sessionHours, boolean cookieSecure) {
    public AppProperties {
        if (jwtSecret == null || jwtSecret.length() < 32 || jwtSecret.startsWith("$")) {
            throw new IllegalArgumentException("JWT_SECRET must be set and at least 32 characters");
        }
    }

    @Override
    public String toString() {
        return "AppProperties[secret hidden]";
    }
}
