package vn.kma.vault;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/auth")
class AuthController {
    private final AuthService auth;
    private final RateLimit limits;

    AuthController(AuthService auth, RateLimit limits) {
        this.auth = auth;
        this.limits = limits;
    }

    @PostMapping("/register")
    ResponseEntity<Void> register(@RequestBody Credentials input) {
        return ResponseEntity.status(auth.register(input.email(), input.password())
            ? HttpStatus.ACCEPTED : HttpStatus.BAD_REQUEST).build();
    }

    @PostMapping("/login")
    ResponseEntity<?> login(@RequestBody Credentials input, HttpServletRequest request) {
        return tokenResponse(auth.login(input.email(), input.password(), limits.address(request)));
    }

    @PostMapping("/refresh")
    ResponseEntity<?> refresh(@RequestBody Refresh input) {
        return tokenResponse(auth.refresh(input.refreshToken()));
    }

    @PostMapping("/logout")
    ResponseEntity<Void> logout(@AuthenticationPrincipal AuthService.Principal principal) {
        auth.revoke(principal.sessionId());
        return ResponseEntity.noContent().build();
    }

    private ResponseEntity<?> tokenResponse(AuthService.Tokens tokens) {
        return tokens == null
            ? ResponseEntity.status(401).body(Map.of("error", "authentication_failed"))
            : ResponseEntity.ok(tokens);
    }

    record Credentials(String email, String password) {}
    record Refresh(String refreshToken) {}
}
