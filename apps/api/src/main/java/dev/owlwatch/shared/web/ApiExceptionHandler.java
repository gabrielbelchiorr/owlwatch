package dev.owlwatch.shared.web;

import dev.owlwatch.identity.application.AccountConflictException;
import dev.owlwatch.shared.RuleViolation;
import org.slf4j.*;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.*;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;

@RestControllerAdvice
public class ApiExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler({AccountConflictException.class, DataIntegrityViolationException.class})
    ProblemDetail conflict(Exception exception) {
        return problem(HttpStatus.CONFLICT, "Não foi possível cadastrar estes dados.");
    }

    /** Mensagens escritas para o usuário: explicam qual regra impediu a ação. */
    @ExceptionHandler(RuleViolation.class)
    ProblemDetail rule(RuleViolation exception) {
        return problem(HttpStatus.BAD_REQUEST, exception.getMessage());
    }

    @ExceptionHandler({
        IllegalArgumentException.class,
        MethodArgumentNotValidException.class,
        HttpMessageNotReadableException.class,
        MethodArgumentTypeMismatchException.class
    })
    ProblemDetail invalid(Exception exception) {
        // Não refletir payload, senha, SQL nem nomes de constraints na resposta.
        return problem(HttpStatus.BAD_REQUEST, "Confira os campos informados e tente novamente.");
    }

    @ExceptionHandler(AuthenticationException.class)
    ProblemDetail credentials(AuthenticationException exception) {
        return problem(HttpStatus.UNAUTHORIZED, "Credenciais inválidas.");
    }

    @ExceptionHandler(AccessDeniedException.class)
    ProblemDetail denied(AccessDeniedException exception) {
        return problem(HttpStatus.FORBIDDEN, "Acesso negado.");
    }

    @ExceptionHandler(ResponseStatusException.class)
    ProblemDetail status(ResponseStatusException exception) {
        String detail =
                switch (exception.getStatusCode().value()) {
                    case 401 -> "Credencial ausente ou inválida.";
                    case 403 -> "Esta ação não está disponível.";
                    case 404 -> "Item não encontrado ou sem acesso.";
                    case 429 -> "Muitas solicitações. Aguarde um pouco e tente novamente.";
                    default -> "Não foi possível concluir a solicitação.";
                };
        var problem = ProblemDetail.forStatusAndDetail(exception.getStatusCode(), detail);
        problem.setProperty("correlationId", MDC.get("correlationId"));
        return problem;
    }

    @ExceptionHandler(Exception.class)
    ProblemDetail unexpected(Exception exception) {
        // Evita que mensagens de JDBC incluam valores enviados pelo usuário.
        log.error("request_failed exceptionType={}", exception.getClass().getSimpleName());
        return problem(
                HttpStatus.INTERNAL_SERVER_ERROR, "Não foi possível concluir a solicitação.");
    }

    private ProblemDetail problem(HttpStatus status, String detail) {
        var problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setProperty("correlationId", MDC.get("correlationId"));
        return problem;
    }
}
