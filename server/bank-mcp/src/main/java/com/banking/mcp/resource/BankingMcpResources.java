package com.banking.mcp.resource;

import com.banking.mcp.client.AccountApiClient;
import com.banking.mcp.client.PaymentApiClient;
import com.banking.mcp.client.TransactionApiClient;
import com.banking.mcp.dto.AccountDetailDto;
import com.banking.mcp.dto.PaymentOrderResponseDto;
import com.banking.mcp.dto.TransactionResponseDto;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.spec.McpSchema.Role;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.mcp.annotation.McpResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/**
 * MCP Resources exposing direct URI and RFC 6570 URI template resources
 * for real-time, read-only inspection of accounts, transactions, payments,
 * and service capabilities.
 * Uses official McpJsonMapper for robust, format-neutral JSON serialization.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BankingMcpResources {

    private final AccountApiClient accountApiClient;
    private final TransactionApiClient transactionApiClient;
    private final PaymentApiClient paymentApiClient;
    private final McpJsonMapper jsonMapper;

    /**
     * Dynamic Resource Template: Account Summary.
     * URI: banking://accounts/{accountNo}/summary
     */
    @McpResource(
            name = "Account Summary Resource",
            title = "Live Account Balance & Status",
            uri = "banking://accounts/{accountNo}/summary",
            description = """
                    Dynamic read-only resource delivering real-time account status,
                    available balance, currency, account type, and ownership demographics
                    for the specified customer account number.
                    """,
            mimeType = "application/json",
            annotations = @McpResource.McpAnnotations(
                    audience = { Role.USER, Role.ASSISTANT },
                    priority = 1.0
            )
    )
    public String getAccountSummaryResource(String accountNo) {
        log.info("[MCP-RESOURCE] Reading account summary for: {}", accountNo);
        try {
            AccountDetailDto detail = this.accountApiClient.getAccountDetail(accountNo, 0, 5);
            return this.jsonMapper.writeValueAsString(detail);
        } catch (IOException e) {
            log.error("[MCP-RESOURCE] Serialization failure for account: {}", accountNo, e);
            return "{\"error\":\"Failed to serialize account summary\"}";
        }
    }

    /**
     * Dynamic Resource Template: Transaction Details.
     * URI: banking://transactions/{referenceNo}/details
     */
    @McpResource(
            name = "Transaction Details Resource",
            title = "Immutable Transaction Audit Details",
            uri = "banking://transactions/{referenceNo}/details",
            description = """
                    Dynamic read-only resource exposing settled amounts, debit/credit parties,
                    Saga lifecycle status, and real-time AI fraud risk score for a given
                    transaction reference.
                    """,
            mimeType = "application/json",
            annotations = @McpResource.McpAnnotations(
                    audience = { Role.USER, Role.ASSISTANT },
                    priority = 0.9
            )
    )
    public String getTransactionDetailsResource(String referenceNo) {
        log.info("[MCP-RESOURCE] Reading transaction details for: {}", referenceNo);
        try {
            TransactionResponseDto response = this.transactionApiClient.getTransactionByReference(referenceNo);
            return this.jsonMapper.writeValueAsString(response);
        } catch (IOException e) {
            log.error("[MCP-RESOURCE] Serialization failure for transaction: {}", referenceNo, e);
            return "{\"error\":\"Failed to serialize transaction details\"}";
        }
    }

    /**
     * Dynamic Resource Template: Payment Order Status.
     * URI: banking://payments/{orderReference}/status
     */
    @McpResource(
            name = "Payment Order Status Resource",
            title = "Merchant Order Settlement Snapshot",
            uri = "banking://payments/{orderReference}/status",
            description = """
                    Dynamic read-only resource providing order status, merchant ID,
                    amount, currency, and settlement transaction ID for a given
                    order reference.
                    """,
            mimeType = "application/json",
            annotations = @McpResource.McpAnnotations(
                    audience = { Role.USER, Role.ASSISTANT },
                    priority = 0.9
            )
    )
    public String getPaymentOrderStatusResource(String orderReference) {
        log.info("[MCP-RESOURCE] Reading payment order status for: {}", orderReference);
        try {
            PaymentOrderResponseDto response = this.paymentApiClient.getPaymentOrder(orderReference);
            return this.jsonMapper.writeValueAsString(response);
        } catch (IOException e) {
            log.error("[MCP-RESOURCE] Serialization failure for payment order: {}", orderReference, e);
            return "{\"error\":\"Failed to serialize payment order status\"}";
        }
    }

    /**
     * Static Direct Resource: Banking Services Catalog.
     * URI: banking://system/services-catalog
     */
    @McpResource(
            name = "Banking Services Catalog",
            title = "Read-Only Banking System Capability Manifest",
            uri = "banking://system/services-catalog",
            description = """
                    Static system resource detailing all available read-only query endpoints,
                    data models, schema constraints, and SLA policies across Account,
                    Transaction, and Payment microservices.
                    """,
            mimeType = "application/json",
            annotations = @McpResource.McpAnnotations(
                    audience = { Role.USER, Role.ASSISTANT },
                    priority = 0.8
            )
    )
    public String getServicesCatalogResource() {
        log.info("[MCP-RESOURCE] Reading static banking services catalog");
        Map<String, Object> catalog = Map.of(
                "platform", "Fraud-Safe Digital Banking System",
                "version", "1.0.0",
                "accessMode", "STRICT_READ_ONLY",
                "queryCapabilities", Map.of(
                        "accountService", Map.of(
                                "service", "account-service",
                                "port", 8082,
                                "readOperations", List.of("GET /api/accounts/{accountNo}?page=0&size=20"),
                                "description", "Account demographics, balance checks, and ledger history"
                        ),
                        "transactionService", Map.of(
                                "service", "transaction-service",
                                "port", 8083,
                                "readOperations", List.of("GET /api/transactions/{referenceNo}", "GET /api/transactions/id/{id}"),
                                "description", "Distributed Saga transaction execution state, AI fraud risk score, and settlement timestamps"
                        ),
                        "paymentService", Map.of(
                                "service", "payment-service",
                                "port", 8085,
                                "readOperations", List.of("GET /api/payments/{orderReference}"),
                                "description", "Merchant checkout order status, payment state (CREATED, PROCESSING, COMPLETED, FAILED), and failure diagnosis"
                        )
                ),
                "securityPolicy", "Strictly GET-only operations permitted. All fund reservation, debit, credit, or checkout creation requests are prohibited on this interface."
        );

        try {
            return this.jsonMapper.writeValueAsString(catalog);
        } catch (IOException e) {
            return "{\"error\":\"Failed to serialize services catalog\"}";
        }
    }
}
