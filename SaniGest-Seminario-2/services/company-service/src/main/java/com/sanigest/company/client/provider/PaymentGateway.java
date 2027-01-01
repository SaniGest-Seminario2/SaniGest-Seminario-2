package com.sanigest.company.client.provider;

import com.sanigest.company.dtos.result.PaymentResult;

import java.math.BigDecimal;

/**
 * Card payment gateway. It is always invoked outside a database transaction.
 * <p>
 * {@code idempotencyKey} identifies the charge: repeating an already approved call with the same key must return the
 * same {@code reference} without charging again. A decline is a result; an exception means "unknown".
 */
public interface PaymentGateway {

    /** Name so that the frontend knows which payment page to open. */
    String provider();

    /** Confirms the payment the customer made on the gateway's page and saves the card for renewals. */
    PaymentResult confirm(String idempotencyKey, BigDecimal amount, String currency, String paymentResult);

    /** Charges a renewal to the saved card. */
    PaymentResult charge(String idempotencyKey, BigDecimal amount, String currency, String cardToken);
}
