package dev.owlwatch.shared;

import java.util.UUID;

/**
 * Algo visível no workspace de uma organização mudou (checagem, incidente, catálogo).
 *
 * <p>Publicado dentro da transação; o stream SSE só reage após o commit, portanto um cliente nunca
 * é avisado de um dado que acabou revertido.
 */
public record OperationsChanged(UUID organizationId) {}
