package com.banking.helpdesk.cache.service;

import com.banking.helpdesk.cache.config.CacheConfig;
import com.banking.helpdesk.cache.model.QueryNormalizer;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.CachePut;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;

import java.util.regex.Pattern;

/**
 * Service providing user-scoped Spring annotation caching for static AI FAQ responses,
 * while bypassing cache for account-, transaction-, or payment-specific queries.
 */
@Service
public class AgentCacheService {

    private static final Pattern ACCOUNT_SPECIFIC_PATTERN = Pattern.compile(
            "(?i)\\b(account|balance|transaction|txn|payment|order|transfer|deposit|withdrawal|statement|ledger|acc-|ord-)\\b"
    );

    /**
     * Checks whether a prompt targets live banking account/transaction/payment state
     * and therefore must never be served from or written to cache.
     */
    public boolean isCacheBypassed(final String prompt) {
        return prompt == null || prompt.isBlank() || ACCOUNT_SPECIFIC_PATTERN.matcher(prompt).find();
    }

    /**
     * Retrieves a user-scoped cached answer for non-account prompts.
     */
    @Cacheable(
            cacheNames = CacheConfig.CACHE_AGENT_RESPONSES,
            key = "T(com.banking.helpdesk.cache.service.AgentCacheService).scopedKey(#userKey, #prompt)",
            condition = "!#root.target.isCacheBypassed(#prompt)",
            unless = "#result == null"
    )
    public String getCachedAnswer(final String userKey, final String prompt) {
        return null;
    }

    /**
     * Stores or updates a user-scoped answer for non-account prompts.
     */
    @CachePut(
            cacheNames = CacheConfig.CACHE_AGENT_RESPONSES,
            key = "T(com.banking.helpdesk.cache.service.AgentCacheService).scopedKey(#userKey, #prompt)",
            condition = "!#root.target.isCacheBypassed(#prompt)"
    )
    public String putAnswer(final String userKey, final String prompt, final String answer) {
        return answer;
    }

    /**
     * Evicts a single user-scoped prompt entry.
     */
    @CacheEvict(
            cacheNames = CacheConfig.CACHE_AGENT_RESPONSES,
            key = "T(com.banking.helpdesk.cache.service.AgentCacheService).scopedKey(#userKey, #prompt)"
    )
    public void evictPrompt(final String userKey, final String prompt) {
    }

    /**
     * Clears all cached AI answers using {@code @CacheEvict(allEntries = true)}.
     */
    @CacheEvict(
            cacheNames = CacheConfig.CACHE_AGENT_RESPONSES,
            allEntries = true
    )
    public void evictAllAnswers() {
    }

    public static String scopedKey(final String userKey, final String prompt) {
        final String safeUser = (userKey != null && !userKey.isBlank()) ? userKey.strip() : "anonymous";
        return safeUser + ":" + QueryNormalizer.normalize(prompt);
    }
}
