package com.banking.gateway.config;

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
                title = "Digital Banking API Gateway (Public Ingress)",
                version = "v1",
                description = "Edge API Gateway providing dynamic routing, distributed token-bucket rate limiting, Resilience4j circuit breakers, and header-based API versioning for all banking microservices.",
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
            if (!hasHeaderParameter(operation, "X-API-Version")) {
                operation.addParametersItem(
                        new Parameter()
                                .name("X-API-Version")
                                .in("header")
                                .required(false)
                                .description("API Version header (e.g. v1). Defaults to 'v1' if omitted.")
                                .example("v1")
                );
            }
            if (!hasHeaderParameter(operation, "X-Correlation-Id")) {
                operation.addParametersItem(
                        new Parameter()
                                .name("X-Correlation-Id")
                                .in("header")
                                .required(false)
                                .description("Distributed tracing UUID correlation header.")
                                .example("550e8400-e29b-41d4-a716-446655440000")
                );
            }
            return operation;
        };
    }

    private boolean hasHeaderParameter(io.swagger.v3.oas.models.Operation operation, String headerName) {
        return operation.getParameters() != null && operation.getParameters().stream()
                .anyMatch(p -> "header".equalsIgnoreCase(p.getIn())
                        && headerName.equalsIgnoreCase(p.getName()));
    }
}
