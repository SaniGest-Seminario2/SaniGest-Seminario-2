package com.sanigest.billing.dtos;

import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.entity.Payment;

import java.time.LocalDate;
import java.util.List;

/** Ficha: la factura, sus cobros (vacíos sin {@code PAYMENTS_READ}) y el "hoy" con que se calcula el atraso. */
public record ReceivableDetail(Invoice invoice, List<Payment> payments, LocalDate today) {

    public ReceivableDetail {
        payments = List.copyOf(payments);
    }
}
