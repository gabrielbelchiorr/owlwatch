package dev.owlwatch.shared.security;

import dev.owlwatch.identity.infrastructure.SessionUser;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;
import java.io.IOException;
import java.util.*;

public class SessionAccessFilter extends OncePerRequestFilter {
    private final JdbcTemplate db;
    private final boolean prod;

    public SessionAccessFilter(JdbcTemplate db, Environment env) {
        this.db = db;
        this.prod = Arrays.asList(env.getActiveProfiles()).contains("prod");
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        // Health é público e deve refletir a própria dependência, mesmo com um cookie de usuário.
        return Set.of("GET", "HEAD").contains(request.getMethod())
                && Set.of(
                                "/actuator/health",
                                "/actuator/health/liveness",
                                "/actuator/health/readiness")
                        .contains(request.getRequestURI());
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        res.setCharacterEncoding("UTF-8");
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof SessionUser user) {
            if (dev.owlwatch.shared.DemoAccounts.readOnly(user.id())
                    && !Set.of("GET", "HEAD", "OPTIONS").contains(req.getMethod())) {
                res.setStatus(403);
                res.setContentType("application/problem+json");
                res.setCharacterEncoding("UTF-8");
                res.getWriter()
                        .write("{\"status\":403,\"title\":\"Demonstração somente leitura\"}");
                return;
            }
            java.util.List<java.util.Map<String, Object>> rows;
            try {
                rows =
                        db.queryForList(
                                "select u.email_verified from app_users u join memberships m on m.user_id=u.id where u.id=? and u.enabled and u.session_version=? and m.organization_id=? and m.role=?",
                                user.id(),
                                user.sessionVersion(),
                                user.organizationId(),
                                user.role().name());
            } catch (org.springframework.dao.DataAccessException unavailable) {
                // Falhar fechado sem revogar uma sessão legítima durante indisponibilidade do
                // banco.
                res.setStatus(503);
                res.setHeader("Retry-After", "5");
                res.setContentType("application/problem+json");
                res.getWriter()
                        .write(
                                "{\"status\":503,\"title\":\"Validação de acesso temporariamente indisponível\"}");
                return;
            }
            if (rows.isEmpty()) {
                SecurityContextHolder.clearContext();
                if (req.getSession(false) != null) req.getSession(false).invalidate();
                res.setStatus(401);
                res.setContentType("application/problem+json");
                res.getWriter().write("{\"status\":401,\"title\":\"Sessão expirada ou revogada\"}");
                return;
            }
            if (prod
                    && !Set.of("GET", "HEAD", "OPTIONS").contains(req.getMethod())
                    && !Boolean.TRUE.equals(rows.getFirst().get("email_verified"))
                    && (req.getRequestURI().startsWith("/api/v1/services")
                            || req.getRequestURI().startsWith("/api/v1/incidents"))) {
                res.setStatus(403);
                res.setContentType("application/problem+json");
                res.getWriter().write("{\"status\":403,\"title\":\"Confirme seu e-mail\"}");
                return;
            }
        }
        chain.doFilter(req, res);
    }
}
