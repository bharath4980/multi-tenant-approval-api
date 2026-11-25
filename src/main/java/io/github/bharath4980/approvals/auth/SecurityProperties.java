package io.github.bharath4980.approvals.auth;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

@Validated
@ConfigurationProperties("app.security")
public record SecurityProperties(
        @NotBlank @Size(min = 32, message = "must be at least 32 characters for HS256") String jwtSecret,
        @NotBlank String jwtIssuer,
        @NotNull Duration tokenTtl,
        @Min(4) @Max(16) int bcryptStrength) {
}
