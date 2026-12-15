package dev.owlwatch.shared.security;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;

public class TelemetryFilter extends OncePerRequestFilter {
    private final String key;

    public TelemetryFilter(String key) {
        this.key = key;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        String header = req.getHeader("Authorization");
        if (req.getRequestURI().equals("/actuator/prometheus")
                && key.length() >= 32
                && header != null
                && header.startsWith("Bearer ")
                && MessageDigest.isEqual(
                        key.getBytes(StandardCharsets.UTF_8),
                        header.substring(7).getBytes(StandardCharsets.UTF_8)))
            SecurityContextHolder.getContext()
                    .setAuthentication(
                            UsernamePasswordAuthenticationToken.authenticated(
                                    "telemetry",
                                    null,
                                    List.of(new SimpleGrantedAuthority("ROLE_TELEMETRY"))));
        chain.doFilter(req, res);
    }
}
