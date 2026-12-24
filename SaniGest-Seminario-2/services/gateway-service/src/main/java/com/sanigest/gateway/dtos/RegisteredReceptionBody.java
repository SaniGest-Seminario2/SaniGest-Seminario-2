package com.sanigest.gateway.dtos;

/** La recepción registrada y cómo queda la compra. */
public record RegisteredReceptionBody(ReceptionBody reception, PurchaseReceptionsBody purchase) {}
