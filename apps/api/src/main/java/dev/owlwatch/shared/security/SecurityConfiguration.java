package dev.owlwatch.shared.security;

import dev.owlwatch.audit.application.AuditService;
import dev.owlwatch.identity.infrastructure.SessionUser;
import dev.owlwatch.identity.infrastructure.AccountUserDetailsService;
import dev.owlwatch.identity.application.MfaService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.*;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.web.authentication.WebAuthenticationDetails;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.*;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import java.time.Clock;
import java.time.Duration;

@Configuration
@EnableMethodSecurity
public class SecurityConfiguration {
    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    /** Dez falhas por conta em quinze minutos; ver ASVS V2.2.1 e ADR 0007. */
    @Bean
    LoginAttemptThrottle loginAttemptThrottle() {
        return new LoginAttemptThrottle(Clock.systemUTC(), 10, Duration.ofMinutes(15), 20_000);
    }

    @Bean
    SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            AuditService audit,
            AccountUserDetailsService details,
            PasswordEncoder encoder,
            MfaService mfa,
            LoginAttemptThrottle attempts,
            JdbcTemplate db,
            Environment env,
            @Value("${OWLWATCH_TELEMETRY_KEY:}") String telemetryKey,
            @Value("${OWLWATCH_TELEMETRY_KEY_FILE:}") String telemetryFile)
            throws Exception {
        var provider =
                new DaoAuthenticationProvider(details) {
                    @Override
                    protected void additionalAuthenticationChecks(
                            UserDetails user, UsernamePasswordAuthenticationToken auth) {
                        super.additionalAuthenticationChecks(user, auth);
                        mfa.require(
                                ((SessionUser) user).id(),
                                auth.getDetails() instanceof MfaDetails data ? data.code : null);
                    }
                };
        provider.setPasswordEncoder(encoder);
        http.authenticationManager(new ProviderManager(provider));
        http.authorizeHttpRequests(auth ->
                // Fim do SSE: o container redespacha uma requisição que já foi autorizada. Sem
                // isto,
                // cada logout com o stream aberto registrava um erro de acesso negado.
                auth.dispatcherTypeMatchers(DispatcherType.ASYNC)
                        .permitAll()
                        .requestMatchers(
                                "/api/v1/auth/csrf",
                                "/api/v1/auth/register",
                                "/api/v1/auth/login",
                                "/api/v1/access/recovery",
                                "/api/v1/access/reset",
                                "/api/v1/access/verify",
                                "/api/v1/access/invite",
                                "/api/v1/access/invite/preview",
                                "/api/v1/public/**",
                                "/api/v1/demo/access",
                                "/api/v1/ingest/deployments",
                                "/api/v1/ping/**")
                        .permitAll()
                        .requestMatchers(
                                "/actuator/health",
                                "/actuator/health/liveness",
                                "/actuator/health/readiness",
                                "/error")
                        .permitAll()
                        .requestMatchers("/actuator/prometheus")
                        .hasRole("TELEMETRY")
                        .requestMatchers("/actuator/**")
                        .denyAll()
                        .requestMatchers("/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html")
                        .hasRole("ADMIN")
                        .anyRequest()
                        .authenticated());
        // Sem CORS: o browser usa a mesma origem via Vite/Nginx. Nenhum wildcard de origem.
        // Ingestão usa token Bearer próprio e ignora a sessão, então não há CSRF a proteger.
        http.csrf(csrf ->
                csrf.csrfTokenRepository(new HttpSessionCsrfTokenRepository())
                        .ignoringRequestMatchers("/api/v1/ingest/**", "/api/v1/ping/**"));
        http.requestCache(cache -> cache.disable());
        http.formLogin(form ->
                form.loginProcessingUrl("/api/v1/auth/login")
                        .usernameParameter("email")
                        .passwordParameter("password")
                        .authenticationDetailsSource(MfaDetails::new)
                        .successHandler((request, response, authentication) -> {
                            SessionUser user = (SessionUser) authentication.getPrincipal();
                            attempts.reset(user.email());
                            // O hash bcrypt só é necessário durante a autenticação; a sessão
                            // guarda um principal sem credenciais.
                            SessionUser stored = user.withoutCredentials();
                            var context = SecurityContextHolder.createEmptyContext();
                            context.setAuthentication(
                                    UsernamePasswordAuthenticationToken.authenticated(
                                            stored, null, stored.getAuthorities()));
                            SecurityContextHolder.setContext(context);
                            new HttpSessionSecurityContextRepository()
                                    .saveContext(context, request, response);
                            audit.record(
                                    user.organizationId(), user.id(), "LOGIN_SUCCEEDED", user.id());
                            response.setStatus(HttpServletResponse.SC_NO_CONTENT);
                        })
                        .failureHandler((request, response, failure) -> {
                            attempts.recordFailure(request.getParameter("email"));
                            writeProblem(response, 401, "Credenciais inválidas");
                        }));
        http.logout(logout ->
                logout.logoutUrl("/api/v1/auth/logout")
                        .addLogoutHandler((request, response, authentication) -> {
                            if (authentication != null
                                    && authentication.getPrincipal() instanceof SessionUser user) {
                                audit.record(
                                        user.organizationId(),
                                        user.id(),
                                        "LOGOUT_SUCCEEDED",
                                        user.id());
                            }
                        })
                        .deleteCookies("OWLWATCH_SESSION")
                        .logoutSuccessHandler(
                                (request, response, authentication) -> response.setStatus(204)));
        http.sessionManagement(
                session -> session.sessionFixation(fixation -> fixation.changeSessionId()));
        http.exceptionHandling(errors ->
                errors.authenticationEntryPoint((request, response, error) ->
                                writeProblem(response, 401, "Autenticação necessária"))
                        .accessDeniedHandler((request, response, error) ->
                                writeProblem(response, 403, "Acesso negado")));
        http.headers(headers ->
                headers.frameOptions(frame -> frame.deny())
                        .addHeaderWriter((request, response) ->
                                response.setHeader(
                                        "Content-Security-Policy",
                                        request.getRequestURI().startsWith("/swagger-ui")
                                                ? "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; object-src 'none'; frame-ancestors 'none'; base-uri 'self'"
                                                : "default-src 'none'; frame-ancestors 'none'; base-uri 'none'"))
                        .referrerPolicy(referrer ->
                                referrer.policy(
                                        ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER)));
        http.addFilterBefore(
                new AuthenticationRateLimitFilter(attempts),
                UsernamePasswordAuthenticationFilter.class);
        http.addFilterBefore(new SessionAccessFilter(db, env), AuthorizationFilter.class);
        if (telemetryKey.isBlank() && !telemetryFile.isBlank())
            telemetryKey =
                    java.nio.file.Files.readString(java.nio.file.Path.of(telemetryFile)).strip();
        http.addFilterBefore(new TelemetryFilter(telemetryKey), AuthorizationFilter.class);
        return http.build();
    }

    private static class MfaDetails extends WebAuthenticationDetails {
        final String code;

        MfaDetails(jakarta.servlet.http.HttpServletRequest request) {
            super(request);
            code = request.getParameter("code");
        }
    }

    private static void writeProblem(HttpServletResponse response, int status, String title)
            throws java.io.IOException {
        response.setStatus(status);
        response.setContentType("application/problem+json");
        response.setCharacterEncoding("UTF-8");
        response.getWriter()
                .write(
                        "{\"type\":\"about:blank\",\"title\":\""
                                + title
                                + "\",\"status\":"
                                + status
                                + "}");
    }
}
