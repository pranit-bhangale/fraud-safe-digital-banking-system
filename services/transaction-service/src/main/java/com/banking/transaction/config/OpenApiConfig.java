package com.banking.transaction.config;

import io.swagger.v3.oas.annotations.OpenAPIDefinition;
import io.swagger.v3.oas.annotations.enums.SecuritySchemeType;
import io.swagger.v3.oas.annotations.info.Contact;
import io.swagger.v3.oas.annotations.info.Info;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.security.SecurityScheme;
import io.swagger.v3.oas.models.parameters.Parameter;
import org.springdoc.core.customizers.OperationCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@OpenAPIDefinition(
        info = @Info(
                title = "Transaction & Saga Service API",
                version = "v1",
                description = "Production-grade distributed financial transaction processing, real-time fraud scoring orchestration, and Saga state management.",
                contact = @Contact(name = "Digital Banking Architecture Team", email = "architecture@bank.com")
        ),
        security = @SecurityRequirement(name = "BearerAuth")
)
@SecurityScheme(
        name = "BearerAuth",
        type = SecuritySchemeType.HTTP,
        scheme = "bearer",
        bearerFormat = "JWT",
        description = "Enter RSA-256 JWT Bearer access token issued by User Service."
)
public class OpenApiConfig {

    @Bean
    public OperationCustomizer customizeApiVersionHeader() {
        return (operation, handlerMethod) -> {
            var existingVersionHeader = operation.getParameters() == null
                    ? java.util.Optional.<Parameter>empty()
                    : operation.getParameters().stream()
                            .filter(p -> "header".equalsIgnoreCase(p.getIn())
                                    && "X-API-Version".equalsIgnoreCase(p.getName()))
                            .findFirst();

            if (existingVersionHeader.isPresent()) {
                Parameter existing = existingVersionHeader.get();
                if (existing.getDescription() == null) {
                    existing.setDescription("API Version header (e.g. v1). Defaults to 'v1' if omitted.");
                }
            } else {
                operation.addParametersItem(
                        new Parameter()
                                .name("X-API-Version")
                                .in("header")
                                .required(false)
                                .description("API Version header (e.g. v1). Defaults to 'v1' if omitted.")
                                .example("v1")
                );
            }
            return operation;
        };
    }
}
