package com.clientflow.auth;

import jakarta.servlet.DispatcherType;
import org.springframework.context.annotation.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.*;
import org.springframework.web.filter.OncePerRequestFilter;

import java.util.Set;

@Configuration
@EnableMethodSecurity
class SecurityConfig {

    @Bean
    SecurityFilterChain security(HttpSecurity http, SessionService sessions) throws Exception {
        // CSRF: SameSite=Strict, plus a header other sites cannot send without CORS (which we don't allow).
        OncePerRequestFilter csrfHeader = new OncePerRequestFilter() {
            @Override
            protected void doFilterInternal(jakarta.servlet.http.HttpServletRequest req,
                                            jakarta.servlet.http.HttpServletResponse res,
                                            jakarta.servlet.FilterChain chain)
                    throws java.io.IOException, jakarta.servlet.ServletException {
                if (!"/api/webhooks/razorpay".equals(req.getRequestURI()) // signed, not cookie-based
                        && !Set.of("GET", "HEAD", "OPTIONS").contains(req.getMethod())
                        && !"1".equals(req.getHeader("X-ClientFlow"))) {
                    res.setStatus(403);
                } else {
                    chain.doFilter(req, res);
                }
            }
        };
        http.csrf(c -> c.disable())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(a -> a
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers("/api/auth/register", "/api/auth/login", "/api/auth/logout",
                                "/api/auth/invite/preview", "/api/auth/invite/accept",
                                "/api/webhooks/razorpay").permitAll()
                        .requestMatchers("/actuator/health", "/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html").permitAll()
                        .requestMatchers("/api/**").authenticated()
                        .anyRequest().permitAll()) // only the React files: every data URL is under /api
                .exceptionHandling(e -> e
                        .authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED))
                        .accessDeniedHandler((req, res, ex) -> res.setStatus(403)))
                .addFilterBefore(csrfHeader, UsernamePasswordAuthenticationFilter.class)
                .addFilterBefore(new SessionFilter(sessions), UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    /** Declared only so Boot does not create a default user and print its password. */
    @Bean
    AuthenticationManager noDefaultUser() {
        return auth -> {
            throw new BadCredentialsException("Use /api/auth/login");
        };
    }
}
