package dev.owlwatch.identity.api;

import dev.owlwatch.identity.application.AccountLifecycle;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/access")
public class RecoveryController {
    private final AccountLifecycle accounts;

    public RecoveryController(AccountLifecycle accounts) {
        this.accounts = accounts;
    }

    @PostMapping("/recovery")
    public ResponseEntity<?> request(@RequestBody Recovery input) {
        long started = System.nanoTime();
        try {
            accounts.requestReset(input.email());
        } finally {
            long remaining = 500_000_000L - (System.nanoTime() - started);
            if (remaining > 0) java.util.concurrent.locks.LockSupport.parkNanos(remaining);
        }
        return ResponseEntity.accepted()
                .body(
                        Map.of(
                                "message",
                                "Se existir uma conta habilitada, as instruções serão enviadas."));
    }

    @PostMapping("/reset")
    public void reset(@RequestBody Reset input) {
        accounts.reset(input.token(), input.password());
    }

    @PostMapping("/verify")
    public void verify(@RequestBody Token input) {
        accounts.verify(input.token());
    }

    @PostMapping("/invite/preview")
    public Object preview(@RequestBody Token input) {
        return accounts.previewInvite(input.token());
    }

    @PostMapping("/invite")
    @ResponseStatus(HttpStatus.CREATED)
    public void acceptInvite(@RequestBody NewMember input) {
        accounts.acceptAsNewUser(input.token(), input.displayName(), input.password());
    }

    public record Token(String token) {}

    public record NewMember(String token, String displayName, String password) {}

    public record Recovery(String email) {}

    public record Reset(String token, String password) {}
}
