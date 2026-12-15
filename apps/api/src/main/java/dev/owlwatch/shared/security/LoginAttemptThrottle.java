package dev.owlwatch.shared.security;

import java.time.*;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Limite de falhas de login por conta (e-mail normalizado), independente do IP de origem.
 *
 * <p>Complementa o limite por IP: impede tentativas distribuídas de senha e de código TOTP contra
 * uma mesma conta. A chave é o e-mail informado, exista a conta ou não, para não criar um oráculo
 * de enumeração. Memória limitada; não substitui um controle distribuído quando houver mais de uma
 * instância.
 */
public final class LoginAttemptThrottle {
    private final Clock clock;
    private final int maxFailures;
    private final Duration window;
    private final int capacity;
    private final Map<String, Failures> failures = new HashMap<>();

    public LoginAttemptThrottle(Clock clock, int maxFailures, Duration window, int capacity) {
        if (maxFailures < 1 || window.isNegative() || window.isZero() || capacity < 1)
            throw new IllegalArgumentException("Configuração de limite inválida.");
        this.clock = clock;
        this.maxFailures = maxFailures;
        this.window = window;
        this.capacity = capacity;
    }

    /** Segundos até a liberação, ou 0 quando a conta pode tentar novamente. */
    public synchronized long retryAfterSeconds(String email) {
        String key = key(email);
        if (key == null) return 0;
        Failures current = failures.get(key);
        Instant now = clock.instant();
        if (current == null || !now.isBefore(current.expires())) return 0;
        if (current.count() < maxFailures) return 0;
        return Math.max(1, (Duration.between(now, current.expires()).toMillis() + 999) / 1000);
    }

    public synchronized void recordFailure(String email) {
        String key = key(email);
        if (key == null) return;
        Instant now = clock.instant();
        Failures current = failures.get(key);
        if (current == null || !now.isBefore(current.expires())) {
            if (failures.size() >= capacity) {
                failures.entrySet().removeIf(entry -> !now.isBefore(entry.getValue().expires()));
                // Sob saturação, descartar a entrada mais antiga é preferível a negar logins.
                if (failures.size() >= capacity)
                    failures.entrySet().stream()
                            .min(Map.Entry.comparingByValue(
                                    (a, b) -> a.expires().compareTo(b.expires())))
                            .map(Map.Entry::getKey)
                            .ifPresent(failures::remove);
            }
            failures.put(key, new Failures(1, now.plus(window)));
            return;
        }
        // A janela não é estendida por novas falhas: o bloqueio termina em tempo previsível.
        failures.put(key, new Failures(current.count() + 1, current.expires()));
    }

    public synchronized void reset(String email) {
        String key = key(email);
        if (key != null) failures.remove(key);
    }

    private static String key(String email) {
        if (email == null) return null;
        String normalized = email.strip().toLowerCase(Locale.ROOT);
        return normalized.isEmpty() || normalized.length() > 254 ? null : normalized;
    }

    private record Failures(int count, Instant expires) {}
}
