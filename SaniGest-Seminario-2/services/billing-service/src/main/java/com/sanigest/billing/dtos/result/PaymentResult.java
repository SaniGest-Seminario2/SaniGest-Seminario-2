package com.sanigest.billing.dtos.result;

import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.entity.Payment;

/** The collection and the invoice after applying it (new balance, payment status and version). */
public record PaymentResult(Payment payment, Invoice invoice) {}
