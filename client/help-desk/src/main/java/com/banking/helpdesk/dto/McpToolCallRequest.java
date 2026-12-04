package com.banking.helpdesk.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.util.Map;

@Schema(description = "Request payload for invoking an MCP tool through the Guardian")
public record McpToolCallRequest(
        @NotBlank(message = "toolName is required")
        @Schema(description = "Name of the tool to invoke", example = "get_account_detail")
        String toolName,

        @NotNull(message = "arguments map is required")
        @Schema(description = "Key-value input parameters for the tool")
        Map<String, Object> arguments
) {
}
