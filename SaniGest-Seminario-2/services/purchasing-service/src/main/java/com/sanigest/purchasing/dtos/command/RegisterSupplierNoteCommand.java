package com.sanigest.purchasing.dtos.command;

import com.sanigest.purchasing.entity.embeddable.AddedTaxes;
import com.sanigest.purchasing.enums.type.SupplierNoteKind;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * A supplier's credit or debit note, already validated in its form ({@code SupplierNotePolicy}). The amounts are the ones
 * the document carries. {@code returned}: goods that were returned to them, from {@code warehouseId} (without it, the purchase's). {@code settlement}: how the money moved, only if
 * the note moves money. {@code SupplierNoteService} checks what depends on the purchase.
 */
public record RegisterSupplierNoteCommand(
    long companyId,
    UUID purchaseId,
    long purchaseVersion,
    SupplierNoteKind kind,
    String ncf,
    LocalDate noteDate,
    String reason,
    BigDecimal goodsAmount,
    BigDecimal servicesAmount,
    BigDecimal itbis,
    AddedTaxes taxes,
    List<ReceptionLineCommand> returned,
    CashPayment settlement,
    UUID idempotencyKey,
    UUID warehouseId,
    boolean allowNegativeStock
) {

    public RegisterSupplierNoteCommand {
        returned = List.copyOf(returned);
    }

    /** What the facade finds out for the returned goods. */
    public RegisterSupplierNoteCommand withStock(UUID warehouse, boolean allowNegative) {
        return new RegisterSupplierNoteCommand(companyId, purchaseId, purchaseVersion, kind, ncf, noteDate, reason,
            goodsAmount, servicesAmount, itbis, taxes, returned, settlement, idempotencyKey,
            warehouse, allowNegative);
    }

    public BigDecimal net() {
        return goodsAmount.add(servicesAmount);
    }

    public BigDecimal total() {
        return net().add(itbis).add(taxes.total());
    }

    /** Without NCF or reason. */
    @Override
    public String toString() {
        return "RegisterSupplierNoteCommand[companyId=" + companyId + ", purchaseId=" + purchaseId + ", kind=" + kind + "]";
    }
}
