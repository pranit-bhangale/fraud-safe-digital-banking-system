package com.banking.helpdesk.guardrail;

import com.banking.helpdesk.guardrail.exception.McpSecurityException;
import com.banking.helpdesk.guardrail.mcp.McpToolSecurityGuardian;
import com.banking.helpdesk.guardrail.validator.PiiMaskingGuardrailValidator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class McpToolSecurityGuardianTest {

    private McpToolSecurityGuardian guardian;

    @BeforeEach
    void setUp() {
        this.guardian = new McpToolSecurityGuardian();
    }

    @Test
    @DisplayName("Whitelisted read-only tool with valid accountNo should succeed")
    void shouldAllowValidAccountDetailCall() {
        Map<String, Object> args = Map.of("accountNo", "ACC-1234567890");
        assertDoesNotThrow(() -> guardian.validateToolExecution("get_account_detail", args));
    }

    @Test
    @DisplayName("Whitelisted read-only tool with valid transaction reference should succeed")
    void shouldAllowValidTransactionReferenceCall() {
        Map<String, Object> args = Map.of("referenceNo", "TXN-1700000000-ABCDEF12");
        assertDoesNotThrow(() -> guardian.validateToolExecution("get_transaction_by_reference", args));
    }

    @Test
    @DisplayName("Whitelisted tool with valid UUID transactionId should succeed")
    void shouldAllowValidTransactionIdCall() {
        Map<String, Object> args = Map.of("transactionId", UUID.randomUUID().toString());
        assertDoesNotThrow(() -> guardian.validateToolExecution("get_transaction_by_id", args));
    }

    @Test
    @DisplayName("Whitelisted tool with invalid UUID transactionId should be blocked")
    void shouldBlockInvalidTransactionId() {
        Map<String, Object> args = Map.of("transactionId", "not-a-valid-uuid");
        McpSecurityException ex = assertThrows(McpSecurityException.class,
                () -> guardian.validateToolExecution("get_transaction_by_id", args));
        assertTrue(ex.getReason().contains("UUID"));
    }

    @Test
    @DisplayName("Unsanctioned mutation tool should be strictly blocked")
    void shouldBlockUnauthorizedMutationTool() {
        Map<String, Object> args = Map.of("accountNo", "ACC-123", "amount", 500);
        McpSecurityException ex = assertThrows(McpSecurityException.class,
                () -> guardian.validateToolExecution("transfer_funds", args));
        assertTrue(ex.getReason().contains("whitelist"));
    }

    @Test
    @DisplayName("SQL injection character in parameter should be detected and blocked")
    void shouldBlockSqlInjectionAttempt() {
        Map<String, Object> args = Map.of("accountNo", "ACC-123456'; DROP TABLE accounts;--");
        McpSecurityException ex = assertThrows(McpSecurityException.class,
                () -> guardian.validateToolExecution("get_account_detail", args));
        assertTrue(ex.getReason().contains("injection"));
    }

    @Test
    @DisplayName("Whitelisted backend health check tool with valid URL should succeed")
    void shouldAllowValidCheckBackendHealth() {
        Map<String, Object> args = Map.of("url", "http://localhost:8082/actuator/health");
        assertDoesNotThrow(() -> guardian.validateToolExecution("check_backend_health", args));
    }

    @Test
    @DisplayName("Whitelisted backend health check with invalid URL scheme should be blocked")
    void shouldBlockInvalidUrlScheme() {
        Map<String, Object> args = Map.of("url", "ftp://localhost:8082/actuator/health");
        McpSecurityException ex = assertThrows(McpSecurityException.class,
                () -> guardian.validateToolExecution("check_backend_health", args));
        assertTrue(ex.getReason().contains("http"));
    }

    @Test
    @DisplayName("PII masking should mask 16-digit payment card numbers")
    void shouldMaskCreditCardNumber() {
        String raw = "Customer card 4111222233334444 completed payment.";
        String masked = PiiMaskingGuardrailValidator.maskSensitivePii(raw);
        assertEquals("Customer card 4111-****-****-4444 completed payment.", masked);
    }
}
