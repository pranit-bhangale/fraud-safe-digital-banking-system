package com.banking.payment.notifier;

import com.banking.payment.entity.PaymentOrder;

/**
 * Extension point invoked after a payment order reaches a terminal state
 * ({@code payment.completed} or {@code payment.failed}).
 * <p>
 * Any Spring bean implementing this interface (e.g., a future webhook dispatcher
 * or message-broker publisher) is automatically invoked in {@code @Order} sequence
 * after the console logger.
 */
public interface PaymentEventNotifier {

    void onPaymentEvent(PaymentOrder order, String eventType);
}
