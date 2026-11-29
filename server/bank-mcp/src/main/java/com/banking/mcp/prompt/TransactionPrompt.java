package com.banking.mcp.prompt;

import io.modelcontextprotocol.spec.McpSchema;
import org.springframework.ai.mcp.annotation.McpArg;
import org.springframework.ai.mcp.annotation.McpPrompt;
import org.springframework.stereotype.Component;

@Component
public class TransactionPrompt {

    @McpPrompt(
            name = "transaction-status-track",
            title = "Track Transaction Status",
            description = """
                    Track a transaction by reference number: Saga lifecycle, settled amount, and AI fraud score.
                    """
    )
    public McpSchema.GetPromptResult trackTransaction(
            @McpArg(name = "referenceNo", title = "Reference Number", description = "Unique transaction reference number (e.g. TXN-1732737600000-ABCDEF12)", required = true) String referenceNo) {
        return PromptSupport.of("Transaction status tracking", """
                Task: track execution status of transaction %s.
                Steps:
                1. Call 'get_transaction_by_reference' with referenceNo: '%s'.
                2. Check status:
                   - COMPLETED: Confirm successful settlement and timestamp.
                   - PENDING: Advise that distributed Saga transfer is in progress.
                   - REJECTED_FRAUD: Explain the fraud engine safety flag (fraudScore) without technical jargon.
                   - FAILED: Clarify that the transfer did not complete and funds were not debited.
                """.formatted(PromptSupport.clean(referenceNo, "unknown"), PromptSupport.clean(referenceNo, "unknown")));
    }

    @McpPrompt(
            name = "transaction-history",
            title = "Transaction History Summary",
            description = """
                    Explain recent transactions and ledger history for an account.
                    """
    )
    public McpSchema.GetPromptResult history(
            @McpArg(name = "accountNo", title = "Account Number", description = "Public bank account number (e.g. ACC-1234567890)", required = true) String accountNo,
            @McpArg(name = "days", title = "Lookback Days", description = "Look-back window in days (default 30)", required = false) String days) {
        return PromptSupport.of("Transaction history", """
                Task: summarize transactions for account %s over the last %s days.
                Steps:
                1. Call 'get_account_detail' with accountNo: '%s' and page: 0, size: 20.
                2. Summarize inflows, outflows, and note any unusually large transfers.
                """.formatted(PromptSupport.clean(accountNo, "unknown"),
                PromptSupport.clean(days, "30"),
                PromptSupport.clean(accountNo, "unknown")));
    }

    @McpPrompt(
            name = "dispute-transaction",
            title = "Dispute Transaction Review",
            description = """
                    Help a customer review a transaction they do not recognize.
                    """
    )
    public McpSchema.GetPromptResult dispute(
            @McpArg(name = "referenceNo", title = "Reference Number", description = "Transaction reference to review", required = true) String referenceNo) {
        return PromptSupport.of("Dispute a transaction", """
                Task: help the customer inspect transaction %s that they do not recognize.
                Steps:
                1. Retrieve transaction details using 'get_transaction_by_reference' for '%s'.
                2. Explain the sender, recipient, amount, date, and current status.
                3. If disputed, explain dispute submission guidance without promising immediate refunds.
                """.formatted(PromptSupport.clean(referenceNo, "unknown"), PromptSupport.clean(referenceNo, "unknown")));
    }
}
