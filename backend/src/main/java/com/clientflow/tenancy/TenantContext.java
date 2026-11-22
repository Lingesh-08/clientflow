package com.clientflow.tenancy;

import java.util.UUID;
import java.util.function.Supplier;

/** Who the current thread is working for. */
public final class TenantContext {

    public record Scope(UUID tenantId, UUID userId, String role, UUID clientId) {
        public static Scope auth(UUID tenantId) {
            return new Scope(tenantId, null, "AUTH", null);
        }
    }

    private static final ThreadLocal<Scope> CURRENT = new ThreadLocal<>();

    private TenantContext() {
    }

    public static Scope current() {
        return CURRENT.get();
    }

    /**
     * The only way to set a scope, so it is impossible to forget the cleanup. Tomcat reuses
     * threads: a leftover scope would hand one agency's data to the next request.
     */
    public static <T> T callAs(Scope scope, Supplier<T> work) {
        Scope previous = CURRENT.get();
        CURRENT.set(scope);
        try {
            return work.get();
        } finally {
            if (previous == null) CURRENT.remove();
            else CURRENT.set(previous);
        }
    }
}
