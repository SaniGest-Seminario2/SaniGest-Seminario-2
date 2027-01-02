package com.sanigest.purchasing.dtos.view;

import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.entity.SupplierPayment;

import java.time.LocalDate;
import java.util.List;

/** Record: the document, its payments, the "today" the delay is calculated with and what is left to withhold. */
public record PayableDetail(Purchase purchase, List<SupplierPayment> payments, LocalDate today,
        Withholdable withholdable) {

    public PayableDetail {
        payments = List.copyOf(payments);
    }
}
