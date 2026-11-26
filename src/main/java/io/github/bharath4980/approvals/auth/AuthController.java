package io.github.bharath4980.approvals.auth;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    @SecurityRequirements // public: no token needed
    @PostMapping("/login")
    public TokenResponse login(@Valid @RequestBody LoginRequest body) {
        JwtService.IssuedToken token = authService.login(body.tenant(), body.email(), body.password());
        return new TokenResponse(token.value(), "Bearer", token.expiresInSeconds());
    }

    public record LoginRequest(@NotBlank String tenant, @NotBlank String email, @NotBlank String password) {
    }

    public record TokenResponse(String accessToken, String tokenType, long expiresIn) {
    }
}
