package com.sanigest.billing.dtos.view;

import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.entity.Payment;

import java.time.LocalDate;
import java.util.List;

/** Record: the invoice, its collections (empty without {@code PAYMENTS_READ}), the "today" used to calculate the days
 * overdue, what the customer can still withhold and the last payment reminder ({@code null} if none). */
public record ReceivableDetail(Invoice invoice, List<Payment> payments, LocalDate today,
        Withholdable withholdable, LocalDate lastReminderOn) {

    public ReceivableDetail {
        payments = List.copyOf(payments);
    }
}
