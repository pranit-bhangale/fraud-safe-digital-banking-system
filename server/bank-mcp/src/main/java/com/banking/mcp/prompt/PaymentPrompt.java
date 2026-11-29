package com.banking.mcp.prompt;

import io.modelcontextprotocol.spec.McpSchema;
import org.springframework.ai.mcp.annotation.McpArg;
import org.springframework.ai.mcp.annotation.McpPrompt;
import org.springframework.stereotype.Component;

@Component
public class PaymentPrompt {

    @McpPrompt(
            name = "payment-order-status",
            title = "Payment Order Status",
            description = """
                    Check merchant checkout payment order settlement status and diagnose checkout failures.
                    """
    )
    public McpSchema.GetPromptResult paymentStatus(
            @McpArg(name = "orderReference", title = "Order Reference", description = "Merchant order reference (e.g. ORD-1732737600000-ABCDEF12)", required = true) String orderReference) {
        return PromptSupport.of("Payment order status check", """
                Task: check settlement status for merchant payment order %s.
                Steps:
                1. Call 'get_payment_order_detail' with orderReference: '%s'.
                2. Review status:
                   - COMPLETED: Confirm order amount, currency, and settlement transaction ID.
                   - PROCESSING: Inform the client that checkout processing is underway.
                   - CREATED: Advise that payment has not yet been submitted by customer.
                   - FAILED: Explain the failureReason and recommend checkout recovery steps.
                """.formatted(PromptSupport.clean(orderReference, "unknown"), PromptSupport.clean(orderReference, "unknown")));
    }
}
