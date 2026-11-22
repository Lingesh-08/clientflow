package com.clientflow.auth;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Token bucket per account: 10 tries at once, then one more every 30 seconds. O(1) per call.
 * The LRU cap stops made-up emails from filling memory. One server only (Redis for several).
 */
@Component
class LoginRateLimiter {
    private static final int CAPACITY = 10;
    private static final int MAX_KEYS = 10_000;
    private static final double REFILL_PER_NANO = 1 / 30e9;

    private record Bucket(double tokens, long at) {}

    private final Map<String, Bucket> buckets = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Bucket> eldest) {
            return size() > MAX_KEYS;
        }
    };

    synchronized void take(String key) {
        long now = System.nanoTime();
        Bucket b = buckets.getOrDefault(key, new Bucket(CAPACITY, now));
        double tokens = Math.min(CAPACITY, b.tokens() + (now - b.at()) * REFILL_PER_NANO);
        if (tokens < 1) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Too many attempts. Wait 30 seconds.");
        }
        buckets.put(key, new Bucket(tokens - 1, now));
    }
}
