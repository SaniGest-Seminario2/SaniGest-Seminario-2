package com.sanigest.purchasing.dtos.view;

import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.entity.PurchaseReception;
import com.sanigest.purchasing.entity.embeddable.PurchaseLine;
import com.sanigest.purchasing.entity.embeddable.PurchaseReceptionLine;
import com.sanigest.purchasing.enums.status.ReceptionStatus;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * A purchase's receipts of goods and what is pending for each product. A purchase registered with complete
 * reception has no
 * receipts: everything was received at that time. The quantities are in each product's own unit, whatever the lines are in.
 */
public record PurchaseReceptions(UUID purchaseId, ReceptionStatus status, long purchaseVersion,
        List<ReceptionProduct> products, List<PurchaseReception> receptions) {

    /** It reads the purchase's lines: call within the transaction. */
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
                new ReceptionProduct(line.getProductId(), line.getProductName(), line.ownUnitQuantity(), BigDecimal.ZERO),
                (left, right) -> new ReceptionProduct(left.productId(), left.productName(),
                    left.ordered().add(right.ordered()), left.received()));
        }
        products.replaceAll((id, receptionProduct) -> new ReceptionProduct(id, receptionProduct.productName(),
            receptionProduct.ordered(),
            complete ? receptionProduct.ordered() : received.getOrDefault(id, BigDecimal.ZERO)));
        return new PurchaseReceptions(purchase.getId(), purchase.getReceptionStatus(), purchase.getVersion(),
            List.copyOf(products.values()), List.copyOf(receptions));
    }

    public boolean nothingPending() {
        return products.stream().allMatch(receptionProduct -> receptionProduct.pending().signum() == 0);
    }
}
