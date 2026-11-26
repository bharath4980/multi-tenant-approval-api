package io.github.bharath4980.approvals.tenant;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** Public sign-up: creates a company (tenant) and its first admin. */
@RestController
@RequestMapping("/api/tenants")
public class TenantController {

    private final TenantService tenantService;

    public TenantController(TenantService tenantService) {
        this.tenantService = tenantService;
    }

    @SecurityRequirements // public: no token needed
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public RegisterTenantResponse register(@Valid @RequestBody RegisterTenantRequest body) {
        TenantService.RegisteredTenant result = tenantService.register(
                body.name(), body.slug(), body.adminEmail(), body.adminName(), body.adminPassword());
        return new RegisterTenantResponse(result.tenant().getId(), result.tenant().getSlug(),
                result.tenant().getName(), result.admin().getId());
    }

    public record RegisterTenantRequest(
            @NotBlank @Size(max = 120) String name,
            @NotBlank @Pattern(regexp = "^[a-zA-Z0-9][a-zA-Z0-9-]{1,58}[a-zA-Z0-9]$",
                    message = "must be 3-60 letters, digits or dashes") String slug,
            @NotBlank @Email @Size(max = 254) String adminEmail,
            @NotBlank @Size(max = 120) String adminName,
            @NotBlank @Size(min = 8, max = 72) String adminPassword) {
    }

    public record RegisterTenantResponse(UUID tenantId, String slug, String name, UUID adminUserId) {
    }
}
