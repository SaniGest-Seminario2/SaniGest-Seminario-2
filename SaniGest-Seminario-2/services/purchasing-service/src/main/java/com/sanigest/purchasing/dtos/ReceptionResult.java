package com.sanigest.purchasing.dtos;

import com.sanigest.purchasing.entity.PurchaseReception;

/** The recorded receipt of goods and how the purchase stands. */
public record ReceptionResult(PurchaseReception reception, PurchaseReceptions detail) {}
