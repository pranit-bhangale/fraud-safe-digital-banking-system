package com.banking.payment.gateway;

import com.banking.payment.entity.PaymentOrder;

/**
 * Extension point for settling a payment order through an external payment gateway
 * or internal transaction processor.
 * <p>
 * To plug in a real gateway (e.g., Stripe, Razorpay, or transaction-service client),
 * register a Spring {@code @Component} implementing this interface; it automatically
 * replaces the default simulated gateway.
 */
public interface PaymentGateway {

    PaymentGatewayResult charge(PaymentOrder order);
}
