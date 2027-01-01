package com.sanigest.gateway.dtos.cash;

import com.sanigest.contract.billing.v1.PaymentMethod;
import com.sanigest.gateway.openapi.AllowedValues;

import org.jspecify.annotations.Nullable;

/** One of the collection's payment methods: {@code paymentId} is the invoice payment created ({@code null} if it applied no amount). */
public record CashTenderBody(
    @AllowedValues(of = PaymentMethod.class) String method,
    String amount,
    @Nullable String reference,
    @Nullable String paymentId
) {}
