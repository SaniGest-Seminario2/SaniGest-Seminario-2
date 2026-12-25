package com.sanigest.billing.dtos;

import com.sanigest.billing.entity.CashCollection;
import com.sanigest.billing.entity.CashSession;
import com.sanigest.billing.entity.Invoice;

/** El cobro en caja, la factura después de aplicarlo y el turno con sus totales nuevos. */
public record CollectionResult(CashCollection collection, Invoice invoice, CashSession session) {}
