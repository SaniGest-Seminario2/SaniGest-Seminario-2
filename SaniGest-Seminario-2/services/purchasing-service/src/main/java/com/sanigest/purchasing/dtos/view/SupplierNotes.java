package com.sanigest.purchasing.dtos.view;

import com.sanigest.purchasing.entity.SupplierNote;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** A record's notes, from first to last, and what can still be returned of each product received. */
public record SupplierNotes(UUID purchaseId, long purchaseVersion, List<SupplierNote> notes, List<Returnable> returnable) {

    /** @param serials those of the units, if the product has them */
    public record Returnable(UUID productId, String productName, BigDecimal quantity, List<String> serials) {}
}
