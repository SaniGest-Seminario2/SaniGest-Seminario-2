package com.sanigest.purchasing.dtos;

import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.entity.SupplierPayment;

import java.time.LocalDate;
import java.util.List;

/** Ficha: el registro, sus pagos y el "hoy" con que se calcula el atraso. */
public record PayableDetail(Purchase purchase, List<SupplierPayment> payments, LocalDate today) {

    public PayableDetail {
        payments = List.copyOf(payments);
    }
}
