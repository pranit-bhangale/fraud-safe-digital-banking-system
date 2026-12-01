package com.banking.payment.interceptor;

import com.banking.payment.entity.PaymentOrder;
import com.banking.payment.notifier.PaymentEventNotifier;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.time.Instant;

/**
 * Console diagnostic notifier that always executes first to print final payment
 * data to standard output before any downstream gateway/webhook listeners run.
 */
@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class PaymentConsoleLogger implements PaymentEventNotifier {

    @Override
    public void onPaymentEvent(PaymentOrder order, String eventType) {
        logPaymentDoneToConsole(order, eventType);
    }

    public void logPaymentDoneToConsole(PaymentOrder order, String eventType) {
        String border = "=".repeat(80);
        System.out.println(border);
        System.out.println(" >>> [FINAL PAYMENT DATA] <<<");
        System.out.println(" Event Type       : " + eventType);
        System.out.println(" Timestamp        : " + Instant.now());
        System.out.println(" Order Reference  : " + order.getOrderReference());
        System.out.println(" User ID          : " + order.getUserId());
        System.out.println(" Merchant ID      : " + order.getMerchantId());
        System.out.println(" Customer Account : " + order.getCustomerAccountNo());
        System.out.println(" Amount           : " + order.getCurrency() + " " + order.getAmount());
        System.out.println(" Payment Status   : " + order.getStatus());
        System.out.println(" Transaction ID   : " + (order.getTransactionId() != null ? order.getTransactionId() : "N/A"));
        if (order.getFailureReason() != null && !order.getFailureReason().isBlank()) {
            System.out.println(" Failure Reason   : " + order.getFailureReason());
        }
        System.out.println(border);

        log.info("Final payment processed: eventType={}, orderRef={}, userId={}, status={}, amount={} {}, txnId={}",
                eventType, order.getOrderReference(), order.getUserId(), order.getStatus(),
                order.getCurrency(), order.getAmount(), order.getTransactionId());
    }
}
