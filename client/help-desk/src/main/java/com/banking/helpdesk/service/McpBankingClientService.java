package com.banking.helpdesk.service;

import com.banking.helpdesk.dto.McpPromptDto;
import com.banking.helpdesk.dto.McpResourceDto;
import com.banking.helpdesk.dto.McpToolCallRequest;
import com.banking.helpdesk.dto.McpToolCallResponse;
import com.banking.helpdesk.dto.McpToolDto;
import com.banking.helpdesk.guardrail.exception.McpSecurityException;
import com.banking.helpdesk.guardrail.mcp.McpToolSecurityGuardian;
import com.banking.helpdesk.guardrail.validator.PiiMaskingGuardrailValidator;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.spec.McpSchema;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.mcp.SyncMcpToolCallbackProvider;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Enterprise Banking MCP Client Service.
 * Connects to the bank-mcp server and enforces Guardian Security validations
 * across all tool calls, resource reads, and prompt requests.
 */
@Slf4j
@Service
public class McpBankingClientService {

    private final McpToolSecurityGuardian guardian;
    private final ObjectMapper objectMapper;
    private final ObjectProvider<SyncMcpToolCallbackProvider> toolCallbackProvider;
    private final ObjectProvider<List<McpSyncClient>> syncClientsProvider;

    public McpBankingClientService(
            McpToolSecurityGuardian guardian,
            ObjectMapper objectMapper,
            ObjectProvider<SyncMcpToolCallbackProvider> toolCallbackProvider,
            ObjectProvider<List<McpSyncClient>> syncClientsProvider
    ) {
        this.guardian = guardian;
        this.objectMapper = objectMapper;
        this.toolCallbackProvider = toolCallbackProvider;
        this.syncClientsProvider = syncClientsProvider;
    }

    /**
     * Lists all available tools from the connected MCP Server.
     */
    public List<McpToolDto> listTools() {
        SyncMcpToolCallbackProvider provider = this.toolCallbackProvider.getIfAvailable();
        if (provider != null) {
            ToolCallback[] callbacks = provider.getToolCallbacks();
            return Arrays.stream(callbacks)
                    .map(cb -> {
                        ToolDefinition def = cb.getToolDefinition();
                        return new McpToolDto(def.name(), def.description(), def.inputSchema());
                    })
                    .toList();
        }
        McpSyncClient client = getPrimaryClient();
        if (client != null) {
            try {
                McpSchema.ListToolsResult result = client.listTools();
                return result.tools().stream()
                        .map(t -> new McpToolDto(t.name(), t.description(), String.valueOf(t.inputSchema())))
                        .toList();
            } catch (Exception ex) {
                log.warn("[MCP-CLIENT] Could not fetch tool definitions from sync client: {}", ex.getMessage());
            }
        }
        return Collections.emptyList();
    }

    private McpSyncClient getPrimaryClient() {
        List<McpSyncClient> clients = this.syncClientsProvider.getIfAvailable();
        if (clients != null && !clients.isEmpty()) return clients.getFirst();
        return null;
    }

    /**
     * Invokes an MCP tool safely through the Security Guardian.
     */
    public McpToolCallResponse callTool(McpToolCallRequest request) {
        long startTime = System.currentTimeMillis();
        String toolName = request.toolName();
        Map<String, Object> arguments = request.arguments();
        this.guardian.validateToolExecution(toolName, arguments);
        try {
            String argumentsJson = this.objectMapper.writeValueAsString(arguments);
            SyncMcpToolCallbackProvider provider = this.toolCallbackProvider.getIfAvailable();
            String rawResult = null;
            if (provider != null) {
                Optional<ToolCallback> callbackOpt = Arrays.stream(provider.getToolCallbacks())
                        .filter(cb -> cb.getToolDefinition().name().equals(toolName))
                        .findFirst();
                if (callbackOpt.isPresent()) rawResult = callbackOpt.get().call(argumentsJson);
            }
            if (rawResult == null) {
                McpSyncClient client = getPrimaryClient();
                if (client == null) {
                    throw new McpSecurityException(toolName, "No active MCP client connected to bank-mcp server");
                }
                McpSchema.CallToolRequest callRequest = McpSchema.CallToolRequest.builder(toolName)
                        .arguments(arguments)
                        .build();
                McpSchema.CallToolResult callResult = client.callTool(callRequest);
                rawResult = this.objectMapper.writeValueAsString(callResult.content());
            }
            String sanitizedResult = PiiMaskingGuardrailValidator.maskSensitivePii(rawResult);
            long latency = System.currentTimeMillis() - startTime;
            log.info("[MCP-CLIENT] [Tool={}] [Status=SUCCESS] [LatencyMs={}] Tool execution completed", toolName, latency);
            Object parsedResult;
            try {
                parsedResult = this.objectMapper.readValue(sanitizedResult, Object.class);
            } catch (Exception e) {
                parsedResult = sanitizedResult;
            }
            return McpToolCallResponse.success(toolName, parsedResult, latency);
        } catch (McpSecurityException ex) {
            long latency = System.currentTimeMillis() - startTime;
            log.warn("[MCP-CLIENT] [Tool={}] [Status=SECURITY_BLOCKED] [Reason={}] [LatencyMs={}]", toolName, ex.getReason(), latency);
            return McpToolCallResponse.failure(toolName, ex.getMessage(), latency);
        } catch (Exception ex) {
            long latency = System.currentTimeMillis() - startTime;
            log.error("[MCP-CLIENT] [Tool={}] [Status=EXECUTION_ERROR] [Error={}] [LatencyMs={}]", toolName, ex.getMessage(), latency, ex);
            return McpToolCallResponse.failure(toolName, "Execution failed: " + ex.getMessage(), latency);
        }
    }

    /**
     * Lists resources registered on the MCP Server.
     */
    public List<McpResourceDto> listResources() {
        McpSyncClient client = getPrimaryClient();
        if (client == null) return Collections.emptyList();
        try {
            McpSchema.ListResourcesResult result = client.listResources();
            return result.resources()
                    .stream()
                    .map(r -> new McpResourceDto(r.uri(), r.name(), r.mimeType(), r.description()))
                    .toList();
        } catch (Exception ex) {
            log.warn("[MCP-CLIENT] Could not fetch resources from MCP server: {}", ex.getMessage());
            return Collections.emptyList();
        }
    }

    /**
     * Reads a resource from the MCP server with strict banking URI validation.
     */
    public String readResource(String uri) {
        if (uri == null || !uri.startsWith("banking://") || uri.contains("..")) {
            log.warn("[MCP-CLIENT] [Verdict=BLOCKED] [Reason=UNAUTHORIZED_RESOURCE_URI] uri: {}", uri);
            throw new McpSecurityException("READ_RESOURCE", "Invalid resource URI. Must begin with 'banking://' without traversal");
        }
        McpSyncClient client = getPrimaryClient();
        if (client == null) {
            throw new McpSecurityException("READ_RESOURCE", "No active MCP client connected");
        }
        try {
            McpSchema.ReadResourceRequest readRequest = McpSchema.ReadResourceRequest.builder(uri).build();
            McpSchema.ReadResourceResult result = client.readResource(readRequest);
            String rawJson = this.objectMapper.writeValueAsString(result.contents());
            return PiiMaskingGuardrailValidator.maskSensitivePii(rawJson);
        } catch (Exception ex) {
            log.error("[MCP-CLIENT] Failed to read resource {}: {}", uri, ex.getMessage());
            throw new RuntimeException("Resource read failed: " + ex.getMessage(), ex);
        }
    }

    /**
     * Lists prompt templates exposed by the MCP server.
     */
    public List<McpPromptDto> listPrompts() {
        McpSyncClient client = getPrimaryClient();
        if (client == null) return Collections.emptyList();
        try {
            McpSchema.ListPromptsResult result = client.listPrompts();
            List<McpPromptDto> dtos = new ArrayList<>();
            for (McpSchema.Prompt p : result.prompts()) {
                List<String> argNames = p.arguments() != null
                        ? p.arguments().stream().map(McpSchema.PromptArgument::name).toList()
                        : Collections.emptyList();
                dtos.add(new McpPromptDto(p.name(), p.description(), argNames));
            }
            return dtos;
        } catch (Exception ex) {
            log.warn("[MCP-CLIENT] Could not fetch prompts from MCP server: {}", ex.getMessage());
            return Collections.emptyList();
        }
    }

    /**
     * Fetches a rendered prompt template with arguments.
     */
    public McpSchema.GetPromptResult getPrompt(String promptName, Map<String, String> arguments) {
        if (promptName == null || promptName.isBlank()) {
            throw new McpSecurityException("GET_PROMPT", "Prompt name must not be blank");
        }
        McpSyncClient client = getPrimaryClient();
        if (client == null) {
            throw new McpSecurityException("GET_PROMPT", "No active MCP client connected");
        }
        Map<String, Object> promptArgs = arguments != null ? new HashMap<>(arguments) : null;
        McpSchema.GetPromptRequest promptRequest = McpSchema.GetPromptRequest.builder(promptName)
                .arguments(promptArgs)
                .build();
        return client.getPrompt(promptRequest);
    }
}
