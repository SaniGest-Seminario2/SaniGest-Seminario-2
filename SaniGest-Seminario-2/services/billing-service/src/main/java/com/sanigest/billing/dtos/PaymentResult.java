package com.sanigest.billing.dtos;

import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.entity.Payment;

/** El cobro y la factura después de aplicarlo (saldo, estado de pago y versión nuevos). */
public record PaymentResult(Payment payment, Invoice invoice) {}
