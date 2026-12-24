package com.sanigest.purchasing.dtos;

import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.entity.PurchaseLine;
import com.sanigest.purchasing.entity.PurchaseReception;
import com.sanigest.purchasing.entity.PurchaseReceptionLine;
import com.sanigest.purchasing.enums.ReceptionStatus;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Recepciones de una compra y lo pendiente de cada producto. Una compra registrada con recepción completa no tiene
 * recepciones: todo se recibió en ese momento.
 */
public record PurchaseReceptions(UUID purchaseId, ReceptionStatus status, long purchaseVersion,
        List<ReceptionProduct> products, List<PurchaseReception> receptions) {

    /** Lee las líneas de la compra: llamar dentro de la transacción. */
    public static PurchaseReceptions of(Purchase purchase, List<PurchaseReception> receptions) {
        Map<UUID, BigDecimal> received = new HashMap<>();
        for (PurchaseReception reception : receptions) {
            for (PurchaseReceptionLine line : reception.getLines()) {
                received.merge(line.getProductId(), line.getQuantity(), BigDecimal::add);
            }
        }
        boolean complete = purchase.getReceptionStatus() == ReceptionStatus.COMPLETE;
        Map<UUID, ReceptionProduct> products = new LinkedHashMap<>();
        for (PurchaseLine line : purchase.getLines()) {
            products.merge(line.getProductId(),
                new ReceptionProduct(line.getProductId(), line.getProductName(), line.getQuantity(), BigDecimal.ZERO),
                (a, b) -> new ReceptionProduct(a.productId(), a.productName(), a.ordered().add(b.ordered()), a.received()));
        }
        products.replaceAll((id, p) -> new ReceptionProduct(id, p.productName(), p.ordered(),
            complete ? p.ordered() : received.getOrDefault(id, BigDecimal.ZERO)));
        return new PurchaseReceptions(purchase.getId(), purchase.getReceptionStatus(), purchase.getVersion(),
            List.copyOf(products.values()), List.copyOf(receptions));
    }

    public boolean nothingPending() {
        return products.stream().allMatch(p -> p.pending().signum() == 0);
    }
}
