package com.sanigest.billing.dtos.view;

import com.sanigest.billing.entity.Payment;

/** A collection with the number of the invoice it lowered. */
public record CustomerPayment(Payment payment, String invoiceNumber) {}
