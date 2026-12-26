package com.sanigest.purchasing.dtos;

import com.sanigest.purchasing.entity.SupplierNote;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** Notas de un registro, de la primera a la última, y lo que aún se puede devolver de cada producto recibido. */
public record SupplierNotes(UUID purchaseId, long purchaseVersion, List<SupplierNote> notes, List<Returnable> returnable) {

    public record Returnable(UUID productId, String productName, BigDecimal quantity) {}
}
