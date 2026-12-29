package dev.owlwatch.identity.application;

import dev.owlwatch.shared.RuleViolation;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

public final class AccountPolicy {
    private AccountPolicy() {}

    public static String normalizeEmail(String email) {
        return email.strip().toLowerCase(Locale.ROOT);
    }

    public static void validatePassword(String password) {
        if (password == null
                || password.length() < 15
                || password.length() > 64
                || password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new RuleViolation("Use de 15 a 64 caracteres, até 72 bytes UTF-8.");
        }
    }
}
