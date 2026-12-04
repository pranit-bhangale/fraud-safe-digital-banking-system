package com.banking.helpdesk.guardrail.exception;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

@ResponseStatus(HttpStatus.FORBIDDEN)
public class McpSecurityException extends RuntimeException {

    private final String toolName;
    private final String reason;

    public McpSecurityException(String toolName, String reason) {
        super("MCP Security Violation [" + toolName + "]: " + reason);
        this.toolName = toolName;
        this.reason = reason;
    }

    public String getToolName() {
        return toolName;
    }

    public String getReason() {
        return reason;
    }
}
