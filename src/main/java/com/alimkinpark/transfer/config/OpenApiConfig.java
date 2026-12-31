package com.alimkinpark.transfer.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    public static final String API_KEY_SCHEME = "ApiKeyAuth";

    @Bean
    public OpenAPI fundTransferOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("Fund Transfer Service API")
                        .version("1.0.0")
                        .description("""
                                Inter-customer fund transfer API.

                                - Authenticate every `/api/**` request with `X-API-Key`.
                                - Send `Idempotency-Key` on every transfer. Replaying the same key with the same payload
                                  returns the original result (`200`, `Idempotent-Replayed: true`) without moving money again.
                                - Reusing a key with a different payload returns `409 IDEMPOTENCY_KEY_REUSED`.
                                - Errors use RFC 9457 Problem Details plus a stable `code` field.
                                - Rate limit: default 10 requests per minute per API key (`429` + `Retry-After`).
                                """))
                .addSecurityItem(new SecurityRequirement().addList(API_KEY_SCHEME))
                .components(new Components().addSecuritySchemes(API_KEY_SCHEME, new SecurityScheme()
                        .type(SecurityScheme.Type.APIKEY)
                        .in(SecurityScheme.In.HEADER)
                        .name("X-API-Key")
                        .description("API key identifying the calling client.")));
    }
}
