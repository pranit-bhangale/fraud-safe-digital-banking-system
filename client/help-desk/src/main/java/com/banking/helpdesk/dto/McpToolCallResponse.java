package com.banking.helpdesk.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

@JsonInclude(JsonInclude.Include.NON_NULL)
@Schema(description = "Guardian-sanitized response from an MCP tool invocation")
public record McpToolCallResponse(
        @Schema(description = "Whether the invocation succeeded", example = "true")
        boolean success,

        @Schema(description = "Name of the invoked tool", example = "get_account_detail")
        String toolName,

        @Schema(description = "Sanitized result content or JSON payload")
        Object result,

        @Schema(description = "Status message or error reason")
        String message,

        @Schema(description = "Execution duration in milliseconds", example = "42")
        long latencyMs
) {
    public static McpToolCallResponse success(String toolName, Object result, long latencyMs) {
        return new McpToolCallResponse(true, toolName, result, "Tool executed successfully", latencyMs);
    }

    public static McpToolCallResponse failure(String toolName, String message, long latencyMs) {
        return new McpToolCallResponse(false, toolName, null, message, latencyMs);
    }
}
