package dev.owlwatch.identity.application;

import dev.owlwatch.audit.application.AuditService;
import dev.owlwatch.identity.infrastructure.SessionUser;
import dev.owlwatch.notifications.application.NotificationService;
import dev.owlwatch.shared.DemoAccounts;
import dev.owlwatch.shared.persistence.Rows;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

@Service
public class AccountLifecycle {
    private final JdbcTemplate db;
    private final NotificationService notifications;
    private final PasswordEncoder passwords;
    private final AuditService audit;
    private final String base;

    public AccountLifecycle(
            JdbcTemplate db,
            NotificationService notifications,
            PasswordEncoder passwords,
            AuditService audit,
            @Value("${owlwatch.public-base-url}") String base) {
        this.db = db;
        this.notifications = notifications;
        this.passwords = passwords;
        this.audit = audit;
        this.base = base;
    }

    @Transactional
    public void requestReset(String email) {
        String normalized = email == null ? "" : AccountPolicy.normalizeEmail(email);
        if (normalized.length() > 254) return;
        var users =
                db.queryForList(
                                "select id,email from app_users where email=? and enabled",
                                normalized)
                        .stream()
                        .filter(u -> !DemoAccounts.reserved((UUID) u.get("id")))
                        .toList();
        if (!users.isEmpty()) {
            var u = users.getFirst();
            UUID id = (UUID) u.get("id");
            boolean recent =
                    Boolean.TRUE.equals(
                            db.queryForObject(
                                    "select exists(select 1 from identity_tokens where user_id=? and purpose='RESET' and created_at>now()-interval '10 minutes' and used_at is null)",
                                    Boolean.class,
                                    id));
            if (!recent) issue(id, null, (String) u.get("email"), "RESET", null);
        }
    }

    @Transactional
    public void requestVerification(SessionUser user) {
        if (Boolean.TRUE.equals(
                db.queryForObject(
                        "select email_verified from app_users where id=?",
                        Boolean.class,
                        user.id()))) return;
        boolean recent =
                Boolean.TRUE.equals(
                        db.queryForObject(
                                "select exists(select 1 from identity_tokens where user_id=? and purpose='VERIFY' and created_at>now()-interval '10 minutes' and used_at is null)",
                                Boolean.class,
                                user.id()));
        if (!recent) issue(user.id(), user.organizationId(), user.email(), "VERIFY", null);
    }

    private void issue(UUID user, UUID org, String email, String purpose, String role) {
        String token = MfaService.randomToken();
        UUID id = UUID.randomUUID();
        db.update(
                "insert into identity_tokens(id,user_id,organization_id,token_hash,purpose,email,role,expires_at) values (?,?,?,?,?,?,?,now()+interval '30 minutes')",
                id,
                user,
                org,
                MfaService.hash(token),
                purpose,
                email,
                role);
        String url = base + "/?action=" + purpose.toLowerCase(Locale.ROOT) + "#token=" + token;
        notifications.queueMail(
                org,
                user,
                id.toString(),
                email,
                "Owlwatch · "
                        + switch (purpose) {
                            case "RESET" -> "Recuperação de acesso";
                            case "VERIFY" -> "Confirme seu e-mail";
                            default -> "Convite para equipe";
                        },
                "Abra o link em até 30 minutos. Ele só pode ser usado uma vez.\n\n"
                        + url
                        + "\n\nSe não solicitou esta ação, ignore a mensagem.");
    }

    @Transactional
    public void reset(String token, String password) {
        AccountPolicy.validatePassword(password);
        var rows =
                db.queryForList(
                        "update identity_tokens set used_at=now() where token_hash=? and purpose='RESET' and used_at is null and expires_at>now() returning user_id",
                        MfaService.hash(token));
        if (rows.isEmpty()) throw new IllegalArgumentException("Link inválido ou expirado.");
        UUID user = (UUID) rows.getFirst().get("user_id");
        db.update(
                "update app_users set password_hash=?,session_version=session_version+1 where id=?",
                passwords.encode(password),
                user);
        db.update(
                "update identity_tokens set used_at=now() where user_id=? and purpose='RESET' and used_at is null",
                user);
        auditForMemberships(user, "PASSWORD_RESET");
    }

    @Transactional
    public void verify(String token, UUID user) {
        int used =
                db.update(
                        "update identity_tokens set used_at=now() where token_hash=? and purpose='VERIFY' and user_id=? and used_at is null and expires_at>now()",
                        MfaService.hash(token),
                        user);
        if (used != 1) throw new IllegalArgumentException("Link inválido ou expirado.");
        db.update("update app_users set email_verified=true where id=?", user);
        auditForMemberships(user, "EMAIL_VERIFIED");
    }

    /**
     * Confirmação apenas com o link. O token é de uso único, expira em 30 minutos, foi enviado à
     * caixa do próprio usuário e está vinculado ao seu ID: possuí-lo prova o controle do e-mail,
     * sem exigir sessão (antes o link exigia login e perdia o token ao abrir a página).
     */
    @Transactional
    public void verify(String token) {
        var rows =
                db.queryForList(
                        "update identity_tokens set used_at=now() where token_hash=? and purpose='VERIFY' and used_at is null and expires_at>now() returning user_id",
                        MfaService.hash(token));
        if (rows.isEmpty()) throw new IllegalArgumentException("Link inválido ou expirado.");
        UUID user = (UUID) rows.getFirst().get("user_id");
        db.update("update app_users set email_verified=true where id=?", user);
        auditForMemberships(user, "EMAIL_VERIFIED");
    }

    /** Dados mínimos para a tela de convite; nada além do que o próprio e-mail já contém. */
    public Map<String, Object> previewInvite(String token) {
        var rows =
                db.queryForList(
                        "select t.email,t.role,o.name as organization_name,exists(select 1 from app_users u where u.email=t.email) as account_exists from identity_tokens t join organizations o on o.id=t.organization_id where t.token_hash=? and t.purpose='INVITE' and t.used_at is null and t.expires_at>now()",
                        MfaService.hash(token));
        if (rows.isEmpty()) throw new IllegalArgumentException("Convite inválido ou expirado.");
        var row = rows.getFirst();
        return Map.of(
                "email", row.get("email"),
                "role", row.get("role"),
                "organizationName", row.get("organization_name"),
                "accountExists", row.get("account_exists"));
    }

    /**
     * Aceite de convite por quem ainda não tem conta. Sem isto, com o cadastro aberto desligado
     * (padrão fora de dev), convites eram inutilizáveis para pessoas novas. O e-mail vem do token,
     * nunca do formulário, e é marcado como verificado porque o link chegou a essa caixa.
     */
    @Transactional
    public UUID acceptAsNewUser(String token, String displayName, String password) {
        AccountPolicy.validatePassword(password);
        String name = displayName == null ? "" : displayName.strip();
        if (name.length() < 2 || name.length() > 100)
            throw new IllegalArgumentException("Informe um nome entre 2 e 100 caracteres.");
        var rows =
                db.queryForList(
                        "select id,email,role,organization_id from identity_tokens where token_hash=? and purpose='INVITE' and used_at is null and expires_at>now() for update",
                        MfaService.hash(token));
        if (rows.isEmpty()) throw new IllegalArgumentException("Convite inválido ou expirado.");
        var row = rows.getFirst();
        String email = (String) row.get("email");
        UUID org = (UUID) row.get("organization_id");
        if (Boolean.TRUE.equals(
                db.queryForObject(
                        "select exists(select 1 from app_users where email=?)",
                        Boolean.class,
                        email)))
            throw new IllegalArgumentException(
                    "Já existe uma conta com este e-mail. Entre e aceite o convite.");
        db.queryForObject("select id from organizations where id=? for update", UUID.class, org);
        if (db.queryForObject(
                        "select count(*) from memberships where organization_id=?",
                        Integer.class,
                        org)
                >= 50) throw new IllegalArgumentException("Equipe cheia.");
        UUID user = UUID.randomUUID();
        db.update(
                "insert into app_users(id,display_name,email,password_hash,email_verified) values (?,?,?,?,true)",
                user,
                name,
                email,
                passwords.encode(password));
        db.update(
                "insert into memberships(id,organization_id,user_id,role) values (?,?,?,?)",
                UUID.randomUUID(),
                org,
                user,
                row.get("role"));
        db.update("update identity_tokens set used_at=now() where id=?", row.get("id"));
        audit.record(org, user, "INVITATION_ACCEPTED", user);
        return user;
    }

    @Transactional
    public void revoke(SessionUser user) {
        db.update("update app_users set session_version=session_version+1 where id=?", user.id());
        auditForMemberships(user.id(), "SESSIONS_REVOKED");
    }

    public Map<String, Object> account(SessionUser user) {
        return db.query(
                        "select id,display_name,email,email_verified,mfa_enabled from app_users where id=?",
                        Rows.MAP,
                        user.id())
                .getFirst();
    }

    public Object organizations(SessionUser user) {
        return db.query(
                "select o.id,o.name,m.role from memberships m join organizations o on o.id=m.organization_id where m.user_id=? order by o.name",
                Rows.MAP,
                user.id());
    }

    public Object team(SessionUser user) {
        return db.query(
                "select u.id,u.display_name,u.email,u.email_verified,m.role from memberships m join app_users u on u.id=m.user_id where m.organization_id=? order by u.display_name",
                Rows.MAP,
                user.organizationId());
    }

    @Transactional
    public void invite(SessionUser user, String email, String role) {
        if (email == null
                || !email.matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]+")
                || email.length() > 254
                || role == null
                || !Set.of("ADMIN", "OPERATOR", "VIEWER").contains(role))
            throw new IllegalArgumentException("Convite inválido.");
        db.queryForObject(
                "select id from organizations where id=? for update",
                UUID.class,
                user.organizationId());
        if (db.queryForObject(
                        "select count(*) from memberships where organization_id=?",
                        Integer.class,
                        user.organizationId())
                >= 50) throw new IllegalArgumentException("Limite de equipe atingido.");
        String normalized = AccountPolicy.normalizeEmail(email);
        if (Boolean.TRUE.equals(
                db.queryForObject(
                        "select exists(select 1 from identity_tokens where organization_id=? and email=? and purpose='INVITE' and used_at is null and expires_at>now())",
                        Boolean.class,
                        user.organizationId(),
                        normalized)))
            throw new IllegalArgumentException("Já existe um convite ativo.");
        issue(null, user.organizationId(), normalized, "INVITE", role);
        audit.record(user.organizationId(), user.id(), "INVITATION_CREATED", user.organizationId());
    }

    @Transactional
    public void accept(SessionUser user, String token) {
        var rows =
                db.queryForList(
                        "select * from identity_tokens where token_hash=? and purpose='INVITE' and used_at is null and expires_at>now() for update",
                        MfaService.hash(token));
        if (rows.isEmpty() || !user.email().equals(rows.getFirst().get("email")))
            throw new IllegalArgumentException("Convite inválido para esta conta.");
        var row = rows.getFirst();
        UUID org = (UUID) row.get("organization_id");
        db.queryForObject("select id from organizations where id=? for update", UUID.class, org);
        if (db.queryForObject(
                        "select count(*) from memberships where organization_id=?",
                        Integer.class,
                        org)
                >= 50) throw new IllegalArgumentException("Equipe cheia.");
        db.update(
                "insert into memberships(id,organization_id,user_id,role) values (?,?,?,?) on conflict(organization_id,user_id) do nothing",
                UUID.randomUUID(),
                org,
                user.id(),
                row.get("role"));
        db.update("update identity_tokens set used_at=now() where id=?", row.get("id"));
        db.update("update app_users set email_verified=true where id=?", user.id());
        audit.record(org, user.id(), "INVITATION_ACCEPTED", user.id());
    }

    @Transactional
    public void member(SessionUser actor, UUID target, String role, boolean remove) {
        if (!remove && (role == null || !Set.of("ADMIN", "OPERATOR", "VIEWER").contains(role)))
            throw new IllegalArgumentException("Papel inválido.");
        db.queryForObject(
                "select id from organizations where id=? for update",
                UUID.class,
                actor.organizationId());
        var rows =
                db.queryForList(
                        "select role from memberships where organization_id=? and user_id=?",
                        actor.organizationId(),
                        target);
        if (rows.isEmpty()) throw new IllegalArgumentException("Membro inválido.");
        if ("ADMIN".equals(rows.getFirst().get("role"))
                && (remove || !"ADMIN".equals(role))
                && db.queryForObject(
                                "select count(*) from memberships where organization_id=? and role='ADMIN'",
                                Integer.class,
                                actor.organizationId())
                        <= 1)
            throw new IllegalArgumentException("A equipe precisa manter um administrador.");
        if (remove)
            db.update(
                    "delete from memberships where organization_id=? and user_id=?",
                    actor.organizationId(),
                    target);
        else
            db.update(
                    "update memberships set role=? where organization_id=? and user_id=?",
                    role,
                    actor.organizationId(),
                    target);
        db.update("update app_users set session_version=session_version+1 where id=?", target);
        audit.record(
                actor.organizationId(),
                actor.id(),
                remove ? "MEMBER_REMOVED" : "MEMBER_ROLE_CHANGED",
                target);
    }

    private void auditForMemberships(UUID user, String action) {
        for (var row :
                db.queryForList("select organization_id from memberships where user_id=?", user))
            audit.record((UUID) row.get("organization_id"), user, action, user);
    }
}
