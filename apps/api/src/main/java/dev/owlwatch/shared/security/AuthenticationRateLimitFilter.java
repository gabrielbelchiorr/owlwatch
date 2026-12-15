package dev.owlwatch.shared.security;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.web.filter.OncePerRequestFilter;
import java.io.IOException;
import java.time.*;

/**
 * Limites de endpoints anônimos em duas camadas: por origem (IP do cliente) e, no login, por conta.
 *
 * <p>O IP vem de {@code request.getRemoteAddr()}. Atrás do proxy do Compose ele só representa o
 * cliente quando {@code server.forward-headers-strategy=native} está ativo e o proxy está na lista
 * de proxies internos do Tomcat (ver ADR 0007). Headers enviados diretamente pelo cliente nunca são
 * lidos aqui.
 */
public final class AuthenticationRateLimitFilter extends OncePerRequestFilter {
    static final String LOGIN = "/api/v1/auth/login";
    private final FixedWindowLimiter limiter = new FixedWindowLimiter(Clock.systemUTC(), 10_000);
    private final LoginAttemptThrottle accounts;

    public AuthenticationRateLimitFilter(LoginAttemptThrottle accounts) {
        this.accounts = accounts;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String path = request.getRequestURI();
        boolean post = "POST".equals(request.getMethod());
        if ((post
                        && (path.equals(LOGIN)
                                || path.equals("/api/v1/auth/register")
                                || path.startsWith("/api/v1/access/")
                                || path.equals("/api/v1/demo/access")))
                || ("GET".equals(request.getMethod()) && path.startsWith("/api/v1/public/"))) {
            boolean login = path.equals(LOGIN);
            boolean registration = path.endsWith("/register");
            boolean publicRead = "GET".equals(request.getMethod());
            var decision =
                    limiter.acquire(
                            path + ":" + request.getRemoteAddr(),
                            publicRead ? 120 : login ? 10 : 5,
                            registration ? Duration.ofHours(1) : Duration.ofMinutes(1));
            if (!decision.allowed()) {
                reject(response, decision.retryAfterSeconds());
                return;
            }
            if (login) {
                long locked = accounts.retryAfterSeconds(request.getParameter("email"));
                if (locked > 0) {
                    reject(response, locked);
                    return;
                }
            }
        }
        chain.doFilter(request, response);
    }

    private static void reject(HttpServletResponse response, long retryAfter) throws IOException {
        response.setHeader("Retry-After", Long.toString(retryAfter));
        response.setStatus(429);
        response.setContentType("application/problem+json");
        response.setCharacterEncoding("UTF-8");
        response.getWriter()
                .write("{\"type\":\"about:blank\",\"title\":\"Muitas tentativas\",\"status\":429}");
    }
}
