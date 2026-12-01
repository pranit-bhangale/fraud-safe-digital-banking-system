package com.banking.mcp.tool;

import com.banking.mcp.client.AccountApiClient;
import com.banking.mcp.client.PaymentApiClient;
import com.banking.mcp.client.TransactionApiClient;
import com.banking.mcp.dto.AccountDetailDto;
import com.banking.mcp.dto.PaymentOrderResponseDto;
import com.banking.mcp.dto.TransactionResponseDto;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.Map;
import java.util.UUID;

/**
 * Banking MCP Tools exposing STRICTLY READ-ONLY inquiry operations for Account,
 * Transaction, and Payment microservices.
 * <p>
 * Under no circumstances does this component expose mutation, state change,
 * debit/credit, reservation, or payment execution endpoints.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BankingMcpTools {

    private final AccountApiClient accountApiClient;
    private final TransactionApiClient transactionApiClient;
    private final PaymentApiClient paymentApiClient;
    private final RestClient.Builder restClientBuilder;

    /**
     * Check health and availability of a backend service URL.
     */
    @McpTool(
            name = "check_backend_health",
            title = "Check Backend Health",
            description = """
                    Connects to the given backend URL and reports whether it is healthy,
                    its HTTP status, and the response time in milliseconds.
                    """,
            generateOutputSchema = true,
            annotations = @McpTool.McpAnnotations(
                    title = "Backend Health Check",
                    readOnlyHint = true,
                    destructiveHint = false,
                    idempotentHint = true
            )
    )
    public Map<String, Object> checkBackendHealth(
            @McpToolParam(description = "Backend health check endpoint URL (e.g. 'http://localhost:8082/actuator/health')", required = true)
            String url
    ) {
        log.info("[MCP-TOOL] check_backend_health called for url: {}", url);
        long start = System.currentTimeMillis();
        try {
            var response = this.restClientBuilder.build()
                    .get()
                    .uri(url)
                    .retrieve()
                    .toBodilessEntity();
            long latency = System.currentTimeMillis() - start;
            int statusCode = response.getStatusCode().value();
            boolean healthy = response.getStatusCode().is2xxSuccessful();
            return Map.of(
                    "healthy", healthy,
                    "status", statusCode,
                    "responseTimeMs", latency,
                    "url", url
            );
        } catch (Exception ex) {
            long latency = System.currentTimeMillis() - start;
            log.warn("[MCP-TOOL] Health check failed for url {}: {}", url, ex.getMessage());
            return Map.of(
                    "healthy", false,
                    "status", 503,
                    "responseTimeMs", latency,
                    "url", url,
                    "error", ex.getMessage() != null ? ex.getMessage() : "Connection failed"
            );
        }
    }

    /**
     * Retrieve complete account details, balances, status, and paginated transaction ledger.
     */
    @McpTool(
            name = "get_account_detail",
            title = "Get Account Details & Ledger",
            description = """
                    Fetches account details, available balance, operational status
                    (ACTIVE, INACTIVE, FROZEN, SUSPENDED, CLOSED), account type
                    (CHECKING, SAVINGS, CREDIT), owner demographic summary, and paginated
                    transaction ledger entries for a specified customer account number.
                    """,
            generateOutputSchema = true,
            annotations = @McpTool.McpAnnotations(
                    title = "Account Details & Ledger Inquiry",
                    readOnlyHint = true,
                    destructiveHint = false,
                    idempotentHint = true
            )
    )
    public AccountDetailDto getAccountDetail(
            @McpToolParam(description = "Unique public banking account number (e.g. 'ACC-1234567890')", required = true)
            String accountNo,

            @McpToolParam(description = "0-indexed transaction ledger page number (default 0)", required = false)
            Integer page,

            @McpToolParam(description = "Transaction ledger page size (default 20, max 100)", required = false)
            Integer size
    ) {
        log.info("[MCP-TOOL] get_account_detail called for accountNo: {}, page: {}, size: {}", accountNo, page, size);
        int pageNumber = (page != null && page >= 0) ? page : 0;
        int pageSize = (size != null && size > 0 && size <= 100) ? size : 20;
        return this.accountApiClient.getAccountDetail(accountNo, pageNumber, pageSize);
    }

    /**
     * Retrieve transaction status, AI fraud risk score, and settlement details by reference number.
     */
    @McpTool(
            name = "get_transaction_by_reference",
            title = "Get Transaction by Reference Number",
            description = """
                    Retrieves real-time transaction details, distributed Saga settlement status
                    (PENDING, COMPLETED, REJECTED_FRAUD, FAILED), real-time AI fraud risk score (0-100),
                    sender/receiver account numbers, settled amount, balance after transaction,
                    and settlement timestamp by unique human-readable transaction reference number.
                    """,
            generateOutputSchema = true,
            annotations = @McpTool.McpAnnotations(
                    title = "Transaction Reference Query",
                    readOnlyHint = true,
                    destructiveHint = false,
                    idempotentHint = true
            )
    )
    public TransactionResponseDto getTransactionByReference(
            @McpToolParam(description = "Unique human-readable transaction reference number (e.g. 'TXN-1732737600000-ABCDEF12')", required = true)
            String referenceNo
    ) {
        log.info("[MCP-TOOL] get_transaction_by_reference called for referenceNo: {}", referenceNo);
        return this.transactionApiClient.getTransactionByReference(referenceNo);
    }

    /**
     * Retrieve transaction status, AI fraud score, and details by internal UUID.
     */
    @McpTool(
            name = "get_transaction_by_id",
            title = "Get Transaction by UUID",
            description = """
                    Queries immutable transaction record, AI fraud risk score, and distributed Saga
                    settlement status using the internal transaction UUID.
                    """,
            generateOutputSchema = true,
            annotations = @McpTool.McpAnnotations(
                    title = "Transaction UUID Query",
                    readOnlyHint = true,
                    destructiveHint = false,
                    idempotentHint = true
            )
    )
    public TransactionResponseDto getTransactionById(
            @McpToolParam(description = "Internal transaction UUID (e.g. '660e8400-e29b-41d4-a716-446655440001')", required = true)
            String id
    ) {
        log.info("[MCP-TOOL] get_transaction_by_id called for id: {}", id);
        UUID transactionUuid = UUID.fromString(id);
        return this.transactionApiClient.getTransactionById(transactionUuid);
    }

    /**
     * Retrieve merchant payment order details and checkout settlement status.
     */
    @McpTool(
            name = "get_payment_order_detail",
            title = "Get Payment Order Details",
            description = """
                    Queries merchant checkout order details, current settlement status
                    (CREATED, PROCESSING, COMPLETED, FAILED), customer account number,
                    order amount, currency, failure reason if rejected, and associated
                    transaction settlement UUID by unique order reference.
                    """,
            generateOutputSchema = true,
            annotations = @McpTool.McpAnnotations(
                    title = "Payment Order Details Query",
                    readOnlyHint = true,
                    destructiveHint = false,
                    idempotentHint = true
            )
    )
    public PaymentOrderResponseDto getPaymentOrderDetail(
            @McpToolParam(description = "Unique merchant order reference (e.g. 'ORD-1732737600000-ABCDEF12')", required = true)
            String orderReference
    ) {
        log.info("[MCP-TOOL] get_payment_order_detail called for orderReference: {}", orderReference);
        return this.paymentApiClient.getPaymentOrder(orderReference);
    }
}
