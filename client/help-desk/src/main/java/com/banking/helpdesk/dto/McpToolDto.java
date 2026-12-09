package com.banking.helpdesk.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Tool definition exposed by the connected MCP Server")
public record McpToolDto(
        @Schema(description = "Tool name", example = "get_account_detail")
        String name,

        @Schema(description = "Tool functional description", example = "Fetch account balance and status")
        String description,

        @Schema(description = "JSON Schema defining input parameters")
        String inputSchema
) {
}
