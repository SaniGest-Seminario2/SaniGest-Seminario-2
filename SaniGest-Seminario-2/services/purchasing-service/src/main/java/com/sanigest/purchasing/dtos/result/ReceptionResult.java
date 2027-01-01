package com.sanigest.purchasing.dtos.result;

import com.sanigest.purchasing.dtos.view.PurchaseReceptions;
import com.sanigest.purchasing.entity.PurchaseReception;

/** The recorded receipt of goods and how the purchase stands. */
public record ReceptionResult(PurchaseReception reception, PurchaseReceptions detail) {}
