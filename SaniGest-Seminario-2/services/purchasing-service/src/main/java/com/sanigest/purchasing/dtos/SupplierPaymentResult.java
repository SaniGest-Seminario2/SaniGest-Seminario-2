package com.sanigest.purchasing.dtos;

import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.entity.SupplierPayment;

/** El pago, el registro después de aplicarlo (saldo, estado de pago y versión nuevos) y lo que falta por retener. */
public record SupplierPaymentResult(SupplierPayment payment, Purchase purchase, Withholdable withholdable) {}
