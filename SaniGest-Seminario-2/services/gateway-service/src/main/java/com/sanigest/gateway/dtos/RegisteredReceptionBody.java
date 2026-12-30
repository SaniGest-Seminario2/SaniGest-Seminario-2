package com.sanigest.gateway.dtos;

/** The recorded receipt of goods and how the purchase stands. */
public record RegisteredReceptionBody(ReceptionBody reception, PurchaseReceptionsBody purchase) {}
