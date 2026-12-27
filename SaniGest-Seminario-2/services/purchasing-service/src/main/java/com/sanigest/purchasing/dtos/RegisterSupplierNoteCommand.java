package com.sanigest.purchasing.dtos;

import com.sanigest.purchasing.entity.AddedTaxes;
import com.sanigest.purchasing.enums.SupplierNoteKind;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Nota de crédito o débito de un proveedor, ya validada en su forma ({@code SupplierNotePolicy}). Los importes son los que
 * trae el documento. {@code returned}: mercancía que se le devolvió. {@code settlement}: cómo se movió el dinero, solo si la
 * nota mueve dinero. Lo que depende de la compra lo comprueba {@code SupplierNoteService}.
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
    UUID idempotencyKey
) {

    public RegisterSupplierNoteCommand {
        returned = List.copyOf(returned);
    }

    public BigDecimal net() {
        return goodsAmount.add(servicesAmount);
    }

    public BigDecimal total() {
        return net().add(itbis).add(taxes.total());
    }

    /** Sin NCF ni motivo. */
    @Override
    public String toString() {
        return "RegisterSupplierNoteCommand[companyId=" + companyId + ", purchaseId=" + purchaseId + ", kind=" + kind + "]";
    }
}
