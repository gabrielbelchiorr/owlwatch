package dev.owlwatch.shared;

/**
 * Regra de negócio violada, com mensagem escrita para o usuário final.
 *
 * <p>Só esta exceção tem a mensagem devolvida pela API. Um {@link IllegalArgumentException} comum
 * pode vir de bibliotecas e carregar valores enviados, então continua com resposta genérica.
 */
public class RuleViolation extends IllegalArgumentException {
    public RuleViolation(String userMessage) {
        super(userMessage);
    }
}
