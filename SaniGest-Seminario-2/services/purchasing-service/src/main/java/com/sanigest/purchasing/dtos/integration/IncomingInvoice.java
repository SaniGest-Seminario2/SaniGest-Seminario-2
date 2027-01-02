package com.sanigest.purchasing.dtos.integration;

import com.sanigest.purchasing.dtos.command.AdditionalTax;
import com.sanigest.purchasing.entity.embeddable.ReceivedInvoiceLine;
import com.sanigest.purchasing.enums.type.PaymentCondition;
import com.sanigest.purchasing.utils.calculator.PurchaseCalculator.Amounts;

import java.time.LocalDate;
import java.util.List;

/**
 * A supplier's electronic invoice (E31), already read by {@code ReceivedInvoiceProvider}. The amounts are the
 * document's: they are not recalculated.
 *
 * @param issuerTaxId RNC or national ID, digits only
 * @param dueDate {@code null} if the document does not carry it
 * @param amounts with the {@code additionalTaxes} inside the total
 */
public record IncomingInvoice(
    String issuerTaxId,
    String issuerName,
    String ncf,
    LocalDate issueDate,
    PaymentCondition paymentCondition,
    LocalDate dueDate,
    Amounts amounts,
    List<AdditionalTax> additionalTaxes,
    List<ReceivedInvoiceLine> lines
) {

    /** No fiscal data. */
    @Override
    public String toString() {
        return "IncomingInvoice[lines=" + lines.size() + "]";
    }
}
