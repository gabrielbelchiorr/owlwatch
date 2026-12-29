package dev.owlwatch.identity.application;

import dev.owlwatch.shared.RuleViolation;
import dev.owlwatch.audit.application.AuditService;
import dev.owlwatch.identity.infrastructure.SessionUser;
import dev.owlwatch.shared.security.SecretCipher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import javax.crypto.*;
import javax.crypto.spec.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.Clock;
import java.util.*;

@Service
public class MfaService {
    private final JdbcTemplate db;
    private final SecretCipher cipher;
    private final Clock clock;
    private final PasswordEncoder passwords;
    private final AuditService audit;
    private static final SecureRandom RANDOM = new SecureRandom();

    public MfaService(
            JdbcTemplate db,
            SecretCipher cipher,
            Clock clock,
            PasswordEncoder passwords,
            AuditService audit) {
        this.db = db;
        this.cipher = cipher;
        this.clock = clock;
        this.passwords = passwords;
        this.audit = audit;
    }

    public boolean available() {
        return cipher.available();
    }

    public static String hash(String text) {
        if (text == null || text.length() > 128) throw new RuleViolation("Código inválido.");
        try {
            return HexFormat.of()
                    .formatHex(
                            MessageDigest.getInstance("SHA-256")
                                    .digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public static String randomToken() {
        byte[] b = new byte[32];
        RANDOM.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    private void password(UUID user, String password) {
        var stored =
                db.queryForObject(
                        "select password_hash from app_users where id=?", String.class, user);
        if (password == null || !passwords.matches(password, stored))
            throw new BadCredentialsException("Credenciais inválidas");
    }

    @Transactional
    public Object begin(SessionUser user, String password) {
        if (!available())
            throw new RuleViolation(
                    "MFA precisa da chave de criptografia configurada pelo operador.");
        password(user.id(), password);
        if (Boolean.TRUE.equals(
                db.queryForObject(
                        "select mfa_enabled from app_users where id=? for update",
                        Boolean.class,
                        user.id()))) throw new RuleViolation("MFA já está ativo.");
        byte[] secret = new byte[20];
        RANDOM.nextBytes(secret);
        String encoded = base32(secret);
        db.update(
                "update app_users set mfa_secret=?,mfa_last_step=-1 where id=?",
                cipher.encrypt(secret, null),
                user.id());
        return Map.of(
                "secret",
                encoded,
                "uri",
                "otpauth://totp/Owlwatch:"
                        + java.net.URLEncoder.encode(user.email(), StandardCharsets.UTF_8)
                        + "?secret="
                        + encoded
                        + "&issuer=Owlwatch&algorithm=SHA1&digits=6&period=30");
    }

    @Transactional
    public Object confirm(SessionUser user, String code) {
        var row =
                db.queryForMap(
                        "select mfa_secret,mfa_enabled from app_users where id=? for update",
                        user.id());
        if (Boolean.TRUE.equals(row.get("mfa_enabled")) || row.get("mfa_secret") == null)
            throw new RuleViolation("Inicie uma nova configuração.");
        long step =
                matchingStep(
                        decrypt((String) row.get("mfa_secret")),
                        code,
                        clock.instant().getEpochSecond() / 30);
        if (step < 0) throw new BadCredentialsException("Código inválido");
        db.update(
                "update app_users set mfa_enabled=true,session_version=session_version+1,mfa_last_step=? where id=?",
                step,
                user.id());
        db.update("delete from mfa_recovery_codes where user_id=?", user.id());
        var recovery = new ArrayList<String>();
        for (int i = 0; i < 10; i++) {
            String value = randomToken().substring(0, 16);
            recovery.add(value);
            db.update(
                    "insert into mfa_recovery_codes(user_id,code_hash) values (?,?)",
                    user.id(),
                    hash(value));
        }
        audit.record(user.organizationId(), user.id(), "MFA_ENABLED", user.id());
        return Map.of("recoveryCodes", recovery);
    }

    @Transactional
    public void require(UUID user, String code) {
        var row =
                db.queryForMap(
                        "select mfa_enabled,mfa_secret,mfa_last_step from app_users where id=? for update",
                        user);
        if (!Boolean.TRUE.equals(row.get("mfa_enabled"))) return;
        if (code == null) throw new BadCredentialsException("Credenciais inválidas");
        if (code.length() == 16
                && db.update(
                                "update mfa_recovery_codes set used_at=now() where user_id=? and code_hash=? and used_at is null",
                                user,
                                hash(code))
                        == 1) return;
        long step =
                matchingStep(
                        decrypt((String) row.get("mfa_secret")),
                        code,
                        clock.instant().getEpochSecond() / 30);
        if (step < 0 || step <= ((Number) row.get("mfa_last_step")).longValue())
            throw new BadCredentialsException("Credenciais inválidas");
        db.update("update app_users set mfa_last_step=? where id=?", step, user);
    }

    @Transactional
    public void disable(SessionUser user, String password, String code) {
        password(user.id(), password);
        require(user.id(), code);
        db.update(
                "update app_users set mfa_enabled=false,mfa_secret=null,mfa_last_step=-1,session_version=session_version+1 where id=?",
                user.id());
        db.update("delete from mfa_recovery_codes where user_id=?", user.id());
        audit.record(user.organizationId(), user.id(), "MFA_DISABLED", user.id());
    }

    public static long matchingStep(byte[] secret, String code, long current) {
        if (code == null || !code.matches("[0-9]{6}")) return -1;
        for (long step = current - 1; step <= current + 1; step++)
            if (MessageDigest.isEqual(
                    totp(secret, step).getBytes(StandardCharsets.US_ASCII),
                    code.getBytes(StandardCharsets.US_ASCII))) return step;
        return -1;
    }

    public static String totp(byte[] secret, long step) {
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(secret, "HmacSHA1"));
            byte[] bytes = mac.doFinal(ByteBuffer.allocate(8).putLong(step).array());
            int offset = bytes[bytes.length - 1] & 15;
            int binary =
                    ((bytes[offset] & 127) << 24)
                            | ((bytes[offset + 1] & 255) << 16)
                            | ((bytes[offset + 2] & 255) << 8)
                            | (bytes[offset + 3] & 255);
            return String.format(Locale.ROOT, "%06d", binary % 1_000_000);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private byte[] decrypt(String value) {
        try {
            return cipher.decrypt(value, null);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new BadCredentialsException("Credenciais inválidas");
        }
    }

    private static String base32(byte[] bytes) {
        String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
        StringBuilder out = new StringBuilder();
        int buffer = 0, bits = 0;
        for (byte b : bytes) {
            buffer = (buffer << 8) | (b & 255);
            bits += 8;
            while (bits >= 5) {
                out.append(alphabet.charAt((buffer >> (bits - 5)) & 31));
                bits -= 5;
            }
        }
        if (bits > 0) out.append(alphabet.charAt((buffer << (5 - bits)) & 31));
        return out.toString();
    }
}
