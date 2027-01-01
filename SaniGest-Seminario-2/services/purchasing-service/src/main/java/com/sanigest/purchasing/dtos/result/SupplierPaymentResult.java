package com.sanigest.purchasing.dtos.result;

import com.sanigest.purchasing.dtos.view.Withholdable;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.entity.SupplierPayment;

/** The payment, the record after applying it (new balance, payment status and version) and what is left to withhold. */
public record SupplierPaymentResult(SupplierPayment payment, Purchase purchase, Withholdable withholdable) {}
