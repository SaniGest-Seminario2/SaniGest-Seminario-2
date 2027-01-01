package com.sanigest.gateway.dtos.purchase;

/** The recorded receipt of goods and how the purchase stands. */
public record RegisteredReceptionBody(ReceptionBody reception, PurchaseReceptionsBody purchase) {}
