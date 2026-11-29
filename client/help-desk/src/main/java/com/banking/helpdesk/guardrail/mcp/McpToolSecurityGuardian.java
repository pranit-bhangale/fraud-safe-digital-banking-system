package com.banking.helpdesk.guardrail.mcp;

import com.banking.helpdesk.guardrail.exception.McpSecurityException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Enterprise Security Guardian for Model Context Protocol (MCP) Tool Invocations.
 * Enforces:
 * 1. Read-only tool whitelist (strictly blocking any mutation or unauthorized tools).
 * 2. Strict input validation and sanitization against SQL injection, command injection, and script attacks.
 * 3. Structured security audit logging.
 */
@Slf4j
@Component
public class McpToolSecurityGuardian {

    public static final Set<String> ALLOWED_TOOLS = Set.of(
            "get_account_detail",
            "get_transaction_by_reference",
            "get_transaction_by_id",
            "get_payment_order_detail",
            "check_backend_health"
    );

    private static final Pattern SAFE_IDENTIFIER = Pattern.compile("^[A-Za-z0-9_-]{3,64}$");
    private static final Pattern INJECTION_CHARS = Pattern.compile("[;'\"<>\0\n\r|&$`]");

    /**
     * Validates an MCP tool execution request before dispatching to the MCP server.
     *
     * @param toolName  The name of the MCP tool to invoke
     * @param arguments The parameters supplied to the tool
     * @throws McpSecurityException if any security check fails
     */
    public void validateToolExecution(String toolName, Map<String, Object> arguments) {
        long startTime = System.currentTimeMillis();
        if (toolName == null || toolName.isBlank()) {
            log.warn("[MCP-GUARDIAN] [Verdict=BLOCKED] [Reason=EMPTY_TOOL_NAME]");
            throw new McpSecurityException("UNKNOWN", "Tool name must not be blank");
        }
        if (!ALLOWED_TOOLS.contains(toolName)) {
            log.warn("[MCP-GUARDIAN] [Tool={}] [Verdict=BLOCKED] [Reason=UNAUTHORIZED_TOOL]", toolName);
            throw new McpSecurityException(toolName, "Tool is not in the sanctioned read-only banking whitelist: " + toolName);
        }
        if (arguments == null || arguments.isEmpty()) {
            log.warn("[MCP-GUARDIAN] [Tool={}] [Verdict=BLOCKED] [Reason=MISSING_ARGUMENTS]", toolName);
            throw new McpSecurityException(toolName, "Tool invocation requires non-empty arguments");
        }
        switch (toolName) {
            case "get_account_detail" -> validateAccountNo(arguments.get("accountNo"));
            case "get_transaction_by_reference" -> validateReferenceNo(arguments.get("referenceNo"));
            case "get_transaction_by_id" -> validateTransactionId(arguments.get("transactionId"));
            case "get_payment_order_detail" -> validateOrderReference(arguments.get("orderReference"));
            case "check_backend_health" -> validateUrl(arguments.get("url"));
            default -> throw new McpSecurityException(toolName, "Unmapped tool handler");
        }
        long latency = System.currentTimeMillis() - startTime;
        log.info("[MCP-GUARDIAN] [Tool={}] [Verdict=PERMITTED] [LatencyMs={}] Security checks passed", toolName, latency);
    }

    private void validateAccountNo(Object accountNoObj) {
        String accountNo = validateStringArgument("get_account_detail", "accountNo", accountNoObj);
        if (!SAFE_IDENTIFIER.matcher(accountNo).matches()) {
            log.warn("[MCP-GUARDIAN] [Tool=get_account_detail] [Verdict=BLOCKED] [Reason=INVALID_ACCOUNT_FORMAT] value: {}", accountNo);
            throw new McpSecurityException("get_account_detail", "Invalid account number format. Must be alphanumeric (3-64 chars)");
        }
    }

    private void validateReferenceNo(Object referenceNoObj) {
        String referenceNo = validateStringArgument("get_transaction_by_reference", "referenceNo", referenceNoObj);
        if (!SAFE_IDENTIFIER.matcher(referenceNo).matches()) {
            log.warn("[MCP-GUARDIAN] [Tool=get_transaction_by_reference] [Verdict=BLOCKED] [Reason=INVALID_REFERENCE_FORMAT]");
            throw new McpSecurityException("get_transaction_by_reference", "Invalid reference number format. Must be alphanumeric (3-64 chars)");
        }
    }

    private void validateTransactionId(Object transactionIdObj) {
        if (transactionIdObj == null) {
            throw new McpSecurityException("get_transaction_by_id", "Parameter 'transactionId' is required");
        }
        String idStr = String.valueOf(transactionIdObj).trim();
        try {
            UUID.fromString(idStr);
        } catch (IllegalArgumentException ex) {
            log.warn("[MCP-GUARDIAN] [Tool=get_transaction_by_id] [Verdict=BLOCKED] [Reason=INVALID_UUID] value: {}", idStr);
            throw new McpSecurityException("get_transaction_by_id", "Parameter 'transactionId' must be a valid UUID");
        }
    }

    private void validateOrderReference(Object orderRefObj) {
        String orderRef = validateStringArgument("get_payment_order_detail", "orderReference", orderRefObj);
        if (!SAFE_IDENTIFIER.matcher(orderRef).matches()) {
            log.warn("[MCP-GUARDIAN] [Tool=get_payment_order_detail] [Verdict=BLOCKED] [Reason=INVALID_ORDER_REF_FORMAT]");
            throw new McpSecurityException("get_payment_order_detail", "Invalid order reference format. Must be alphanumeric (3-64 chars)");
        }
    }

    private void validateUrl(Object urlObj) {
        String url = validateStringArgument("check_backend_health", "url", urlObj);
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            log.warn("[MCP-GUARDIAN] [Tool=check_backend_health] [Verdict=BLOCKED] [Reason=INVALID_URL_SCHEME] value: {}", url);
            throw new McpSecurityException("check_backend_health", "URL must start with http:// or https://");
        }
        if (url.contains("..") || url.contains(" ") || url.contains(";") || url.contains("'") || url.contains("\"") || url.contains("<") || url.contains(">")) {
            log.warn("[MCP-GUARDIAN] [Tool=check_backend_health] [Verdict=BLOCKED] [Reason=SUSPICIOUS_URL] value: {}", url);
            throw new McpSecurityException("check_backend_health", "URL contains illegal or suspicious characters");
        }
    }

    private String validateStringArgument(String toolName, String paramName, Object value) {
        if (value == null) {
            throw new McpSecurityException(toolName, "Required parameter '" + paramName + "' is missing");
        }
        String str = String.valueOf(value).trim();
        if (str.isBlank()) {
            throw new McpSecurityException(toolName, "Parameter '" + paramName + "' must not be blank");
        }
        if (INJECTION_CHARS.matcher(str).find()) {
            log.warn("[MCP-GUARDIAN] [Tool={}] [Verdict=BLOCKED] [Reason=INJECTION_CHAR_DETECTED] param: {}", toolName, paramName);
            throw new McpSecurityException(toolName, "Potential injection character detected in parameter: " + paramName);
        }
        return str;
    }
}
