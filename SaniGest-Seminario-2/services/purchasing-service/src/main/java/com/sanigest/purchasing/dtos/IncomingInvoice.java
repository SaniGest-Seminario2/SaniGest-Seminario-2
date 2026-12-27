package com.sanigest.purchasing.dtos;

import com.sanigest.purchasing.entity.ReceivedInvoiceLine;
import com.sanigest.purchasing.enums.PaymentCondition;
import com.sanigest.purchasing.policy.PurchaseCalculator.Amounts;

import java.time.LocalDate;
import java.util.List;

/**
 * Factura electrónica (E31) de un proveedor, ya leída por {@code ReceivedInvoiceProvider}. Los importes son los del
 * documento: no se recalculan.
 *
 * @param issuerTaxId RNC o cédula, solo dígitos
 * @param dueDate {@code null} si el documento no lo trae
 * @param amounts con los {@code additionalTaxes} dentro del total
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

    /** Sin datos fiscales. */
    @Override
    public String toString() {
        return "IncomingInvoice[lines=" + lines.size() + "]";
    }
}
