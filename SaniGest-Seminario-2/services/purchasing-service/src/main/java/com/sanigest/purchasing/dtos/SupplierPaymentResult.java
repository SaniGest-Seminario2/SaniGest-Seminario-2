package com.sanigest.purchasing.dtos;

import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.entity.SupplierPayment;

/** El pago y el registro después de aplicarlo (saldo, estado de pago y versión nuevos). */
public record SupplierPaymentResult(SupplierPayment payment, Purchase purchase) {}
