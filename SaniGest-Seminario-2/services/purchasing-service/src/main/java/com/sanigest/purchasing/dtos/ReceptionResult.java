package com.sanigest.purchasing.dtos;

import com.sanigest.purchasing.entity.PurchaseReception;

/** La recepción registrada y cómo queda la compra. */
public record ReceptionResult(PurchaseReception reception, PurchaseReceptions detail) {}
