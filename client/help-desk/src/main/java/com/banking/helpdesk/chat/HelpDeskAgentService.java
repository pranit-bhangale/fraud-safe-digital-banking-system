package com.banking.helpdesk.chat;

import com.banking.helpdesk.cache.service.AgentCacheService;
import com.banking.helpdesk.constant.StreamEventConstant;
import com.banking.helpdesk.guardrail.exception.GuardrailViolationException;
import com.banking.helpdesk.guardrail.service.GuardrailService;
import com.banking.helpdesk.security.McpAuthContext;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.session.advisor.SessionAdvisors;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

import java.util.Map;

/**
 * Main AI Agent service for Praya.
 * Enforces input/output guardrails, isolates user sessions and caches, and propagates
 * the logged-in user's Bearer JWT through Spring AI tool calls to {@code bank-mcp}.
 */
@Slf4j
@Service
public class HelpDeskAgentService implements AiService {

    private final ChatClient chatClient;
    private final ObjectMapper objectMapper;
    private final AgentCacheService agentCacheService;
    private final GuardrailService guardrailService;

    public HelpDeskAgentService(
            final ChatClient chatClient,
            final ObjectMapper objectMapper,
            final AgentCacheService agentCacheService,
            final GuardrailService guardrailService
    ) {
        this.chatClient = chatClient;
        this.objectMapper = objectMapper;
        this.agentCacheService = agentCacheService;
        this.guardrailService = guardrailService;
    }

    @Override
    public Flux<ServerSentEvent<String>> askAiAgent(final String prompt, final String conversationId) {
        final long startTime = System.currentTimeMillis();
        final String userKey = McpAuthContext.resolveCurrentUserKey();
        final String userAuthorization = McpAuthContext.resolveCurrentAuthorization();
        final String scopedConversationId = userKey + ":" + conversationId;
        final ChatEventStream events = new ChatEventStream(this.objectMapper);

        try {
            this.guardrailService.validateInput(prompt);
        } catch (GuardrailViolationException ex) {
            log.warn("[AI-AGENT] [INPUT-BLOCKED] user={}, conversationId={}, reason={}",
                    userKey, conversationId, ex.getMessage());
            return Flux.just(
                    ChatEventStream.sse(StreamEventConstant.EVENT_ERROR, ex.getMessage()),
                    ChatEventStream.sse(StreamEventConstant.EVENT_DONE, "")
            );
        }

        final boolean bypassCache = this.agentCacheService.isCacheBypassed(prompt);
        if (!bypassCache) {
            final String cachedAnswer = this.agentCacheService.getCachedAnswer(userKey, prompt);
            if (cachedAnswer != null && !cachedAnswer.isBlank()) {
                final long latencyMs = System.currentTimeMillis() - startTime;
                log.info("[AI-AGENT] [CACHE-HIT] user={}, conversationId={}, cachedCharacters={}, latencyMs={}",
                        userKey, conversationId, cachedAnswer.length(), latencyMs);
                final Flux<ServerSentEvent<String>> cachedStream =
                        Flux.fromArray(cachedAnswer.split("(?<=\\s)|(?<=\\n)")).map(events::token);
                return events.mergeWith(cachedStream);
            }
        }

        log.info("[AI-AGENT] [INFERENCE-START] user={}, conversationId={}, bypassCache={}",
                userKey, conversationId, bypassCache);
        final StringBuilder answerAccumulator = new StringBuilder();
        final var promptSpec = this.chatClient
                .prompt()
                .advisors(events.observer())
                .advisors(SessionAdvisors.session(scopedConversationId))
                .user(prompt);

        if (userAuthorization != null && !userAuthorization.isBlank()) {
            promptSpec.toolContext(Map.of(McpAuthContext.TOOL_CONTEXT_AUTH_KEY, userAuthorization));
        }

        final Flux<ServerSentEvent<String>> answerTokens = promptSpec
                .stream()
                .content()
                .doOnNext(answerAccumulator::append)
                .doOnComplete(() -> {
                    final String fullResponse = answerAccumulator.toString();
                    final long durationMs = System.currentTimeMillis() - startTime;
                    if (!fullResponse.isBlank()) {
                        try {
                            this.guardrailService.validateOutput(fullResponse);
                            if (!bypassCache && !events.hasInvokedTools()) {
                                this.agentCacheService.putAnswer(userKey, prompt, fullResponse);
                            }
                            log.info("[AI-AGENT] [RESPONSE-COMPLETE] user={}, conversationId={}, generatedCharacters={}, toolsInvoked={}, durationMs={}",
                                    userKey, conversationId, fullResponse.length(), events.hasInvokedTools(), durationMs);
                        } catch (GuardrailViolationException ex) {
                            log.warn("[AI-AGENT] [OUTPUT-BLOCKED] user={}, conversationId={}, output validation failed={}",
                                    userKey, conversationId, ex.getMessage());
                        }
                    }
                })
                .map(events::token);
        return events.mergeWith(answerTokens);
    }
}
