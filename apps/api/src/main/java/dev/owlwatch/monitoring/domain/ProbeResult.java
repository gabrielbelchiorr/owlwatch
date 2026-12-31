package dev.owlwatch.monitoring.domain;

import java.time.Instant;
import java.util.Set;

public record ProbeResult(
        Integer httpStatus,
        Long latencyMs,
        String outcome,
        String errorCode,
        Instant certificateExpiresAt,
        Details details) {
    /**
     * Falhas do próprio Owlwatch (fila do probe cheia, cancelamento no desligamento, internet local
     * fora). Não dizem nada sobre o serviço monitorado e nunca devem virar amostra, contar para
     * incidente ou para o SLO.
     */
    private static final Set<String> INTERNAL =
            Set.of("PROBE_CAPACITY", "CANCELLED", "LOCAL_NETWORK");

    /** Erros que também aconteceriam se a internet do próprio Owlwatch caísse. */
    private static final Set<String> NETWORK =
            Set.of("TIMEOUT", "DNS_ERROR", "CONNECTION_REFUSED", "CONNECTION_ERROR");

    /** Tempos por etapa e o que foi observado; qualquer campo pode faltar. */
    public record Details(
            Integer dnsMs,
            Integer connectMs,
            Integer tlsMs,
            Integer firstByteMs,
            String address,
            String location,
            String evidence) {
        public static final Details NONE = new Details(null, null, null, null, null, null, "");
    }

    public ProbeResult {
        if (details == null) details = Details.NONE;
    }

    public ProbeResult(
            Integer httpStatus,
            Long latencyMs,
            String outcome,
            String errorCode,
            Instant certificateExpiresAt) {
        this(httpStatus, latencyMs, outcome, errorCode, certificateExpiresAt, Details.NONE);
    }

    public boolean healthy() {
        return "HEALTHY".equals(outcome);
    }

    public boolean degraded() {
        return "DEGRADED".equals(outcome);
    }

    public boolean internal() {
        return errorCode != null && INTERNAL.contains(errorCode);
    }

    public boolean networkFailure() {
        return errorCode != null && NETWORK.contains(errorCode);
    }

    public static ProbeResult failure(String code) {
        return new ProbeResult(null, null, "FAILED", code, null);
    }
}
