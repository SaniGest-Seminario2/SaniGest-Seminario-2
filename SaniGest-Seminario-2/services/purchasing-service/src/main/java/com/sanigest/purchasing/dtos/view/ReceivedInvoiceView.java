package com.sanigest.purchasing.dtos.view;

import com.sanigest.purchasing.entity.ReceivedInvoice;

import java.util.UUID;

/**
 * Received invoice with what the company already has of it.
 *
 * @param supplierId supplier with the issuer's RNC; {@code null} if it is not registered
 * @param purchase that supplier's purchase, expense or asset with the same e-NCF; {@code null} if it is not
 * registered yet
 */
public record ReceivedInvoiceView(ReceivedInvoice invoice, UUID supplierId, PurchaseLink purchase) {

    public record PurchaseLink(UUID supplierId, String ncf, UUID id, String number) {}
}
