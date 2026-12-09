package com.banking.helpdesk.controller;

import com.banking.helpdesk.dto.McpPromptDto;
import com.banking.helpdesk.dto.McpResourceDto;
import com.banking.helpdesk.dto.McpToolCallRequest;
import com.banking.helpdesk.dto.McpToolCallResponse;
import com.banking.helpdesk.dto.McpToolDto;
import com.banking.helpdesk.service.McpBankingClientService;
import io.modelcontextprotocol.spec.McpSchema;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * REST controller providing secured client endpoints to query the MCP server,
 * execute read-only tools through the Guardian, read resources, and inspect prompts.
 */
@Slf4j
@RestController
@RequestMapping("/api/mcp")
@RequiredArgsConstructor
@Tag(name = "MCP Client & Guardian", description = "Endpoints for discovering and securely executing Model Context Protocol tools and resources")
public class McpClientController {

    private final McpBankingClientService mcpService;

    @GetMapping("/tools")
    @Operation(summary = "List Available MCP Tools", description = "Lists all tools exposed by the connected bank-mcp server.")
    public ResponseEntity<List<McpToolDto>> listTools() {
        return ResponseEntity.ok(this.mcpService.listTools());
    }

    @PostMapping("/tools/execute")
    @Operation(summary = "Execute Tool through Security Guardian", description = "Executes an approved read-only MCP tool with strict input sanitization, anti-injection checks, and PII masking.")
    public ResponseEntity<McpToolCallResponse> executeTool(@Valid @RequestBody McpToolCallRequest request) {
        log.info("[MCP-REST] Request to execute tool: {}", request.toolName());
        McpToolCallResponse response = this.mcpService.callTool(request);
        return ResponseEntity.ok(response);
    }

    @GetMapping("/resources")
    @Operation(summary = "List MCP Resources", description = "Lists all banking resources available on the connected server.")
    public ResponseEntity<List<McpResourceDto>> listResources() {
        return ResponseEntity.ok(this.mcpService.listResources());
    }

    @GetMapping("/resources/read")
    @Operation(summary = "Read MCP Resource", description = "Reads a banking resource via URI (e.g. banking://accounts/ACC-1234567890).")
    public ResponseEntity<Map<String, Object>> readResource(
            @Parameter(description = "URI of the banking resource to read", required = true)
            @RequestParam("uri") String uri
    ) {
        String content = this.mcpService.readResource(uri);
        return ResponseEntity.ok(Map.of("uri", uri, "content", content));
    }

    @GetMapping("/prompts")
    @Operation(summary = "List MCP Prompts", description = "Lists prompt templates exposed by the MCP server.")
    public ResponseEntity<List<McpPromptDto>> listPrompts() {
        return ResponseEntity.ok(this.mcpService.listPrompts());
    }

    @PostMapping("/prompts/{name}")
    @Operation(summary = "Get Rendered Prompt", description = "Renders an MCP prompt template with provided arguments.")
    public ResponseEntity<McpSchema.GetPromptResult> getPrompt(
            @PathVariable("name") String name,
            @RequestBody(required = false) Map<String, String> arguments
    ) {
        Map<String, String> safeArgs = arguments != null ? arguments : Collections.emptyMap();
        return ResponseEntity.ok(this.mcpService.getPrompt(name, safeArgs));
    }
}
