package com.banking.helpdesk.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Resource metadata exposed by the connected MCP Server")
public record McpResourceDto(
        @Schema(description = "Resource URI", example = "banking://accounts/ACC-1234567890")
        String uri,

        @Schema(description = "Resource name", example = "Account Resource")
        String name,

        @Schema(description = "Resource MIME type", example = "application/json")
        String mimeType,

        @Schema(description = "Resource description")
        String description
) {
}
