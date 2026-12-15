package dev.owlwatch.shared.security;

import java.time.*;
import java.util.HashMap;
import java.util.Map;

/** Limitador local, com memória limitada. Não substitui controle distribuído no ingress. */
public final class FixedWindowLimiter {
    private final Clock clock;
    private final int capacity;
    private final Map<String, Window> windows = new HashMap<>();

    public FixedWindowLimiter(Clock clock, int capacity) {
        this.clock = clock;
        this.capacity = capacity;
    }

    public synchronized Decision acquire(String key, int limit, Duration period) {
        Instant now = clock.instant();
        Window window = windows.get(key);
        if (window == null || !now.isBefore(window.expires())) {
            if (windows.size() >= capacity) {
                windows.entrySet().removeIf(entry -> !now.isBefore(entry.getValue().expires()));
                if (windows.size() >= capacity) return new Decision(false, 60);
            }
            windows.put(key, new Window(1, now.plus(period)));
            return new Decision(true, 0);
        }
        if (window.count() >= limit) {
            return new Decision(
                    false,
                    Math.max(1, (Duration.between(now, window.expires()).toMillis() + 999) / 1000));
        }
        windows.put(key, new Window(window.count() + 1, window.expires()));
        return new Decision(true, 0);
    }

    private record Window(int count, Instant expires) {}

    public record Decision(boolean allowed, long retryAfterSeconds) {}
}
