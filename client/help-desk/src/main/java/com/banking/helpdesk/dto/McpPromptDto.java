package com.banking.helpdesk.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

@Schema(description = "Prompt template exposed by the connected MCP Server")
public record McpPromptDto(
        @Schema(description = "Prompt name", example = "account-inquiry")
        String name,

        @Schema(description = "Prompt description", example = "Generate banking assistance prompt for account inquiry")
        String description,

        @Schema(description = "List of required or optional argument names")
        List<String> argumentNames
) {
}
