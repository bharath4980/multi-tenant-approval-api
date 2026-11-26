package io.github.bharath4980.approvals.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.License;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Interactive API docs at /swagger-ui.html, with a "Authorize" button for the JWT. */
@Configuration(proxyBeanMethods = false)
public class OpenApiConfig {

    static final String BEARER = "bearerAuth";

    @Bean
    OpenAPI approvalApiDocs() {
        return new OpenAPI()
                .info(new Info()
                        .title("Multi-Tenant Approval Workflow API")
                        .version("0.1.0")
                        .description("""
                                Try it in four calls:
                                1. **POST /api/tenants** to register a company (you become its ADMIN).
                                2. **POST /api/auth/login** with the tenant slug, email and password.
                                3. Click **Authorize** and paste the `accessToken`.
                                4. Create users and a workflow, then submit and approve requests.

                                `POST /api/requests` needs an `Idempotency-Key` header (8-100 characters).
                                Approve/reject/cancel need the `version` you last read.
                                Source: https://github.com/bharath4980/multi-tenant-approval-api""")
                        .license(new License().name("Source on GitHub")
                                .url("https://github.com/bharath4980/multi-tenant-approval-api")))
                .components(new Components().addSecuritySchemes(BEARER, new SecurityScheme()
                        .type(SecurityScheme.Type.HTTP).scheme("bearer").bearerFormat("JWT")))
                .addSecurityItem(new SecurityRequirement().addList(BEARER));
    }
}
