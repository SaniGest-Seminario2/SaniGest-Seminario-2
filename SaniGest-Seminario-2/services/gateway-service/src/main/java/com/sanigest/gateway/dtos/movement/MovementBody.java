package com.sanigest.gateway.dtos.movement;

import com.sanigest.contract.billing.v1.MovementCategory;
import com.sanigest.contract.billing.v1.MovementConcept;
import com.sanigest.contract.billing.v1.MovementOrigin;
import com.sanigest.contract.billing.v1.MovementType;
import com.sanigest.contract.billing.v1.PaymentMethod;
import com.sanigest.gateway.openapi.AllowedValues;

import org.jspecify.annotations.Nullable;

/**
 * Row of income and expenses. {@code concept} is {@code null} if nobody wrote it: {@code conceptCode} says it, with
 * {@code sourceNumber}, the invoice or purchase. {@code category} and {@code method} are {@code null} in an internal transfer;
 * {@code method}, also in cash sales and purchases that did not record it. {@code voided} ones do not count in any total.
 */
public record MovementBody(
    String id,
    String number,
    String date,
    @Nullable String concept,
    @AllowedValues(of = MovementConcept.class) @Nullable String conceptCode,
    @Nullable String sourceNumber,
    @AllowedValues(of = MovementCategory.class) @Nullable String category,
    @AllowedValues(of = MovementType.class) String type,
    @AllowedValues(of = MovementOrigin.class) String origin,
    @AllowedValues(of = PaymentMethod.class) @Nullable String method,
    String amount,
    boolean voided
) {}
