package dev.owlwatch.identity.api;

import dev.owlwatch.shared.RuleViolation;
import dev.owlwatch.identity.application.*;
import dev.owlwatch.identity.domain.Role;
import dev.owlwatch.identity.infrastructure.SessionUser;
import jakarta.servlet.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.web.bind.annotation.*;
import java.util.*;

@RestController
@RequestMapping("/api/v1/account")
public class AccountController {
    private final AccountLifecycle accounts;
    private final MfaService mfa;
    private final JdbcTemplate db;

    public AccountController(AccountLifecycle accounts, MfaService mfa, JdbcTemplate db) {
        this.accounts = accounts;
        this.mfa = mfa;
        this.db = db;
    }

    @GetMapping
    public Object me(@AuthenticationPrincipal SessionUser u) {
        var result = new LinkedHashMap<String, Object>(accounts.account(u));
        result.put("mfaAvailable", mfa.available());
        return result;
    }

    @PostMapping("/verification")
    public void request(@AuthenticationPrincipal SessionUser u) {
        accounts.requestVerification(u);
    }

    @PostMapping("/verify")
    public void verify(@AuthenticationPrincipal SessionUser u, @RequestBody Token input) {
        accounts.verify(input.token(), u.id());
    }

    @PostMapping("/revoke-sessions")
    public void revoke(@AuthenticationPrincipal SessionUser u) {
        accounts.revoke(u);
    }

    @GetMapping("/organizations")
    public Object organizations(@AuthenticationPrincipal SessionUser u) {
        return accounts.organizations(u);
    }

    @PostMapping("/organizations/{id}/switch")
    public void switchOrg(
            @AuthenticationPrincipal SessionUser u,
            @PathVariable UUID id,
            HttpServletRequest req,
            HttpServletResponse res) {
        renew(u, id, req, res);
    }

    private void renew(
            SessionUser u, UUID org, HttpServletRequest request, HttpServletResponse response) {
        var members =
                db.queryForList(
                        "select m.role,u.session_version from memberships m join app_users u on u.id=m.user_id where m.organization_id=? and m.user_id=? and u.enabled",
                        org,
                        u.id());
        if (members.isEmpty()) throw new RuleViolation("Organização não autorizada.");
        var member = members.getFirst();
        var principal =
                new SessionUser(
                        u.id(),
                        org,
                        u.displayName(),
                        u.email(),
                        Role.valueOf((String) member.get("role")),
                        "",
                        true,
                        ((Number) member.get("session_version")).longValue());
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(
                        principal, null, principal.getAuthorities()));
        SecurityContextHolder.setContext(context);
        request.changeSessionId();
        new HttpSessionSecurityContextRepository().saveContext(context, request, response);
        new HttpSessionCsrfTokenRepository().saveToken(null, request, response);
    }

    @GetMapping("/team")
    public Object team(@AuthenticationPrincipal SessionUser u) {
        return accounts.team(u);
    }

    @PostMapping("/invites")
    @PreAuthorize("hasRole('ADMIN')")
    public void invite(@AuthenticationPrincipal SessionUser u, @RequestBody Invite i) {
        accounts.invite(u, i.email(), i.role());
    }

    @PostMapping("/accept-invite")
    public void accept(@AuthenticationPrincipal SessionUser u, @RequestBody Token i) {
        accounts.accept(u, i.token());
    }

    @PutMapping("/team/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public void member(
            @AuthenticationPrincipal SessionUser u, @PathVariable UUID id, @RequestBody Member i) {
        accounts.member(u, id, i.role(), i.remove());
    }

    @PostMapping("/mfa/begin")
    public Object begin(@AuthenticationPrincipal SessionUser u, @RequestBody Mfa i) {
        return mfa.begin(u, i.password());
    }

    @PostMapping("/mfa/confirm")
    public Object confirm(
            @AuthenticationPrincipal SessionUser u,
            @RequestBody Mfa i,
            HttpServletRequest req,
            HttpServletResponse res) {
        var result = mfa.confirm(u, i.code());
        renew(u, u.organizationId(), req, res);
        return result;
    }

    @PostMapping("/mfa/disable")
    public void disable(@AuthenticationPrincipal SessionUser u, @RequestBody Mfa i) {
        mfa.disable(u, i.password(), i.code());
    }

    public record Token(String token) {}

    public record Invite(String email, String role) {}

    public record Member(String role, boolean remove) {}

    public record Mfa(String password, String code) {}
}
