package com.sanigest.purchasing.dtos;

import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.entity.SupplierPayment;

import java.time.LocalDate;
import java.util.List;

/** Ficha: el registro, sus pagos, el "hoy" con que se calcula el atraso y lo que falta por retener. */
public record PayableDetail(Purchase purchase, List<SupplierPayment> payments, LocalDate today,
        Withholdable withholdable) {

    public PayableDetail {
        payments = List.copyOf(payments);
    }
}
