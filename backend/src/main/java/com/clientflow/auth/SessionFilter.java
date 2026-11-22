package com.clientflow.auth;

import com.clientflow.tenancy.TenantContext;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.WebUtils;

import java.io.IOException;
import java.util.List;

/** Layer 1: cookie -> verified user -> scope for exactly this request. */
class SessionFilter extends OncePerRequestFilter {
    private final SessionService sessions;

    SessionFilter(SessionService sessions) {
        this.sessions = sessions;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        var cookie = WebUtils.getCookie(req, SessionService.COOKIE);
        var scope = cookie == null ? null : sessions.resolve(cookie.getValue()).orElse(null);
        if (scope == null) {
            chain.doFilter(req, res);
            return;
        }
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new UsernamePasswordAuthenticationToken(
                scope.userId(), null, List.of(new SimpleGrantedAuthority("ROLE_" + scope.role()))));
        SecurityContextHolder.setContext(context);

        Exception failure = TenantContext.callAs(scope, () -> {
            try {
                chain.doFilter(req, res);
                return null;
            } catch (IOException | ServletException e) {
                return e;
            }
        });
        if (failure instanceof IOException e) throw e;
        if (failure instanceof ServletException e) throw e;
    }
}
