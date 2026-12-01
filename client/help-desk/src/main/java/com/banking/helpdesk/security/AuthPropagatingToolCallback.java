package com.banking.helpdesk.security;

import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.ai.tool.metadata.ToolMetadata;

import java.util.Objects;

/**
 * {@link ToolCallback} decorator that binds the user's Bearer JWT from Spring AI's
 * {@link ToolContext} onto {@link McpAuthContext} during tool invocation so Reactor/worker
 * thread hops still forward end-user identity to {@code bank-mcp}.
 */
public final class AuthPropagatingToolCallback implements ToolCallback {

    private final ToolCallback delegate;

    public AuthPropagatingToolCallback(final ToolCallback delegate) {
        this.delegate = Objects.requireNonNull(delegate, "delegate ToolCallback must not be null");
    }

    @Override
    public ToolDefinition getToolDefinition() {
        return delegate.getToolDefinition();
    }

    @Override
    public ToolMetadata getToolMetadata() {
        return delegate.getToolMetadata();
    }

    @Override
    public String call(final String toolInput) {
        return delegate.call(toolInput);
    }

    @Override
    public String call(final String toolInput, final ToolContext toolContext) {
        String auth = null;
        if (toolContext != null && toolContext.getContext() != null) {
            final Object raw = toolContext.getContext().get(McpAuthContext.TOOL_CONTEXT_AUTH_KEY);
            if (raw instanceof String s && !s.isBlank()) {
                auth = s;
            }
        }
        return McpAuthContext.runWithAuthorization(auth, () -> delegate.call(toolInput, toolContext));
    }
}
