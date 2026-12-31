package dev.owlwatch.demo;

import dev.owlwatch.identity.domain.Role;
import dev.owlwatch.identity.infrastructure.SessionUser;
import dev.owlwatch.monitoring.application.ServiceCatalog;
import dev.owlwatch.monitoring.infrastructure.SafeHttpProbe;
import dev.owlwatch.shared.DemoAccounts;
import jakarta.servlet.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.*;

@RestController
public class DemoController {
    private final JdbcTemplate db;
    private final SafeHttpProbe probe;
    private final PasswordEncoder passwords;
    private final TransactionTemplate tx;
    private final ServiceCatalog services;
    public static final UUID ORG = DemoAccounts.ORGANIZATION,
            GUEST = DemoAccounts.GUEST,
            OWNER = DemoAccounts.OWNER;

    public DemoController(
            JdbcTemplate db,
            SafeHttpProbe probe,
            PasswordEncoder passwords,
            TransactionTemplate tx,
            ServiceCatalog services) {
        this.db = db;
        this.probe = probe;
        this.passwords = passwords;
        this.tx = tx;
        this.services = services;
    }

    @GetMapping("/api/v1/public/config")
    public Object config() {
        return Map.of("demoEnabled", probe.demoEnabled());
    }

    @PostMapping("/api/v1/demo/access")
    public void access(HttpServletRequest req, HttpServletResponse res) {
        if (!probe.demoEnabled()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        tx.executeWithoutResult(status -> {
            db.update(
                    "insert into organizations(id,name) values (?,'Owlwatch Demo') on conflict(id) do nothing",
                    ORG);
            db.queryForObject(
                    "select id from organizations where id=? for update", UUID.class, ORG);
            String hash =
                    passwords.encode(dev.owlwatch.identity.application.MfaService.randomToken());
            db.update(
                    "insert into app_users(id,display_name,email,password_hash,email_verified) values (?,'Visitante Demo','viewer@owlwatch.example.test',?,true),(?,'Demo Owner','owner@owlwatch.example.test',?,true) on conflict(id) do nothing",
                    GUEST,
                    hash,
                    OWNER,
                    hash);
            db.update(
                    "insert into memberships(id,organization_id,user_id,role) values (?,?,?,'VIEWER'),(?,?,?,'ADMIN') on conflict(organization_id,user_id) do nothing",
                    UUID.randomUUID(),
                    ORG,
                    GUEST,
                    UUID.randomUUID(),
                    ORG,
                    OWNER);
            if (db.queryForObject(
                            "select count(*) from monitored_services where organization_id=?",
                            Integer.class,
                            ORG)
                    == 0) {
                var owner =
                        new SessionUser(
                                OWNER,
                                ORG,
                                "Demo Owner",
                                "owner@owlwatch.example.test",
                                Role.ADMIN,
                                "",
                                true);
                services.save(
                        owner,
                        null,
                        new ServiceCatalog.ServiceInput(
                                "Checkout API",
                                "Serviço isolado de demonstração",
                                "demo:checkout",
                                "STAGING",
                                "Equipe de operações",
                                "demo,checkout",
                                "HIGH",
                                5,
                                2500,
                                500,
                                200,
                                "ok",
                                "1. Conferir o histórico.\n2. Identificar se a falha é de latência, HTTP ou conexão.\n3. Aguardar recuperação do cenário isolado.\n4. Registrar a revisão.",
                                99,
                                true,
                                false,
                                null,
                                null,
                                null));
            }
        });
        long version =
                db.queryForObject(
                        "select session_version from app_users where id=?", Long.class, GUEST);
        var user =
                new SessionUser(
                        GUEST,
                        ORG,
                        "Visitante Demo",
                        "viewer@owlwatch.example.test",
                        Role.VIEWER,
                        "",
                        true,
                        version);
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(
                        user, null, user.getAuthorities()));
        SecurityContextHolder.setContext(context);
        req.getSession(true);
        req.changeSessionId();
        new HttpSessionSecurityContextRepository().saveContext(context, req, res);
        new HttpSessionCsrfTokenRepository().saveToken(null, req, res);
    }

    @PostMapping("/api/v1/demo/scenario")
    @PreAuthorize("hasRole('ADMIN')")
    public Object scenario(@RequestBody Scenario input) {
        return probe.controlDemo(input.mode());
    }

    public record Scenario(String mode) {}
}
