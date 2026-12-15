package dev.owlwatch.identity.application;

public class AccountConflictException extends RuntimeException {
    public AccountConflictException() {
        super("Não foi possível cadastrar estes dados.");
    }
}
