package com.banking.mcp.prompt;

import io.modelcontextprotocol.spec.McpSchema;
import org.springframework.ai.mcp.annotation.McpArg;
import org.springframework.ai.mcp.annotation.McpPrompt;
import org.springframework.stereotype.Component;

@Component
public class AccountPrompt {

    @McpPrompt(
            name = "account-summary",
            title = "Account Summary",
            description = """
                    Summarize an account: balance, operational status, and recent ledger activity.
                    """
    )
    public McpSchema.GetPromptResult accountSummary(
            @McpArg(name = "accountNo", title = "Account Number", description = "Public bank account number (e.g. ACC-1234567890)", required = true) String accountNo) {
        return PromptSupport.of("Account summary", """
                Task: give the customer a clear summary of account %s.
                Steps:
                1. Call the read-only tool 'get_account_detail' using accountNo: '%s'.
                2. Verify account operational status (e.g. ACTIVE, FROZEN, SUSPENDED).
                3. Report available balance, currency, and summarize the most recent transaction entries.
                Format: short paragraph followed by a clean summary.
                """.formatted(PromptSupport.clean(accountNo, "unknown"), PromptSupport.clean(accountNo, "unknown")));
    }

    @McpPrompt(
            name = "account-issue-triage",
            title = "Account Issue Triage",
            description = """
                    Diagnose why an account is blocked, restricted, or showing unexpected operational status.
                    """
    )
    public McpSchema.GetPromptResult accountIssue(
            @McpArg(name = "accountNo", title = "Account Number", description = "Public bank account number (e.g. ACC-1234567890)", required = true) String accountNo,
            @McpArg(name = "issue", title = "Issue Description", description = "Customer's description of the problem", required = false) String issue) {
        return PromptSupport.of("Account issue triage", """
                Task: investigate an operational issue with account %s.
                Reported issue: %s
                Steps:
                1. Inspect account status using 'get_account_detail'.
                2. Explain the likely reason for any restrictions without revealing internal database identifiers.
                3. Suggest appropriate customer resolution steps.
                """.formatted(PromptSupport.clean(accountNo, "unknown"),
                PromptSupport.clean(issue, "not specified")));
    }
}
