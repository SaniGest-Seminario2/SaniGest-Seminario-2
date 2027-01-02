package com.sanigest.billing.mappers;

import com.sanigest.billing.entity.CreditNote;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.entity.ManualMovement;
import com.sanigest.billing.entity.MoneyAccount;
import com.sanigest.billing.entity.MovementSupport;
import com.sanigest.billing.entity.Payment;
import com.sanigest.billing.entity.Quote;
import com.sanigest.billing.entity.RecurringInvoice;
import com.sanigest.billing.entity.embeddable.CreditNoteLine;
import com.sanigest.billing.entity.embeddable.InvoiceLine;
import com.sanigest.billing.entity.embeddable.SaleTaxes;
import com.sanigest.contract.audit.event.DocumentSnapshot;
import com.sanigest.contract.audit.event.LineDescription;

import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.util.List;

/**
 * What the audit log compares of each document. The codes of the fields are part of what is stored: the screens translate them,
 * so they are not renamed. The header goes before the lines: of a very long document, what is left out is the last lines.
 */
public final class AuditSnapshotMapper {

    private AuditSnapshotMapper() {}

    public static DocumentSnapshot of(Invoice invoice) {
        var snapshot = new DocumentSnapshot()
            .with("status", invoice.getStatus())
            .with("receiptType", invoice.getReceiptType())
            .with("ncf", invoice.getNcf())
            .with("customerName", invoice.getCustomerName())
            .with("customerTaxId", invoice.getCustomerTaxId())
            .with("paymentCondition", invoice.getPaymentCondition())
            .with("issueDate", invoice.getIssueDate())
            .with("dueDate", invoice.getDueDate())
            .with("incomeType", invoice.getIncomeType())
            .with("warehouseId", invoice.getWarehouseId())
            .with("paymentMethod", invoice.getPaymentMethod())
            .with("paymentAccountId", invoice.getPaymentAccountId())
            .with("paymentReference", invoice.getPaymentReference())
            .with("quoteNumber", invoice.getQuoteNumber())
            .with("notes", invoice.getNotes());
        addAmounts(snapshot, invoice.getSubtotal(), invoice.getDiscount(), invoice.getItbis(), invoice.getTaxes(),
            invoice.getTotal());
        return addLines(snapshot, invoice.getLines());
    }

    /** What a payment or a credit note moves of an invoice, which is otherwise immutable. */
    public static DocumentSnapshot ofBalance(Invoice invoice) {
        return new DocumentSnapshot()
            .with("balance", invoice.getBalance())
            .withPositive("credited", invoice.getCredited())
            .with("paymentStatus", invoice.getPaymentStatus());
    }

    public static DocumentSnapshot of(Quote quote) {
        var snapshot = new DocumentSnapshot()
            .with("status", quote.getStatus())
            .with("customerName", quote.getCustomerName())
            .with("customerTaxId", quote.getCustomerTaxId())
            .with("issueDate", quote.getIssueDate())
            .with("validUntil", quote.getValidUntil())
            .with("invoiceNumber", quote.getInvoiceNumber())
            .with("notes", quote.getNotes());
        addAmounts(snapshot, quote.getSubtotal(), quote.getDiscount(), quote.getItbis(), SaleTaxes.NONE, quote.getTotal());
        return addLines(snapshot, quote.getLines());
    }

    public static DocumentSnapshot of(RecurringInvoice recurring) {
        var snapshot = new DocumentSnapshot()
            .with("status", recurring.getStatus())
            .with("customerName", recurring.getCustomerName())
            .with("customerTaxId", recurring.getCustomerTaxId())
            .with("frequency", recurring.getFrequency())
            .with("nextDate", recurring.getNextDate())
            .with("endDate", recurring.getEndDate())
            .with("creditDays", recurring.getCreditDays())
            .with("incomeType", recurring.getIncomeType())
            .with("notes", recurring.getNotes());
        addAmounts(snapshot, recurring.getSubtotal(), recurring.getDiscount(), recurring.getItbis(), SaleTaxes.NONE,
            recurring.getTotal());
        return addLines(snapshot, recurring.getLines());
    }

    public static DocumentSnapshot of(CreditNote note) {
        var snapshot = new DocumentSnapshot()
            .with("ncf", note.getNcf())
            .with("invoiceNumber", note.getInvoiceNumber())
            .with("customerName", note.getCustomerName())
            .with("customerTaxId", note.getCustomerTaxId())
            .with("issueDate", note.getIssueDate())
            .with("restocked", note.isRestocked())
            .withPositive("refunded", note.getRefunded())
            .with("refundMethod", note.getRefundMethod())
            .with("refundAccountId", note.getRefundAccountId())
            .with("refundReference", note.getRefundReference());
        addAmounts(snapshot, note.getSubtotal(), note.getDiscount(), note.getItbis(), note.getTaxes(), note.getTotal());
        return addLines(snapshot, note.getLines().stream().map(CreditNoteLine::getCredited).toList());
    }

    public static DocumentSnapshot of(Payment payment, Invoice invoice) {
        return new DocumentSnapshot()
            .with("invoiceNumber", invoice.getNumber())
            .with("customerName", invoice.getCustomerName())
            .with("paymentDate", payment.getPaymentDate())
            .with("amount", payment.getAmount())
            .withPositive("isrWithheld", payment.getIsrWithheld())
            .withPositive("itbisWithheld", payment.getItbisWithheld())
            .with("paymentMethod", payment.getMethod())
            .with("accountId", payment.getAccountId())
            .with("reference", payment.getReference())
            .with("notes", payment.getNotes());
    }

    public static DocumentSnapshot of(ManualMovement movement) {
        return new DocumentSnapshot()
            .with("type", movement.getType())
            .with("date", movement.getDate())
            .with("category", movement.getCategory())
            .with("taxType", movement.getTaxType())
            .with("concept", movement.getConcept())
            .with("amount", movement.getAmount())
            .with("paymentMethod", movement.getMethod())
            .with("accountId", movement.getAccountId())
            .with("destinationAccountId", movement.getDestinationAccountId())
            .with("party", movement.getParty())
            .with("reference", movement.getReference())
            .with("notes", movement.getNotes());
    }

    /** Another file with the same name is a change too: its content is compared, and never told. */
    public static DocumentSnapshot of(MovementSupport support) {
        return new DocumentSnapshot()
            .with("supportFile", support.getFileName())
            .withHidden("supportContent", support.getContent() == null ? null : ByteBuffer.wrap(support.getContent()));
    }

    public static DocumentSnapshot of(MoneyAccount account) {
        return new DocumentSnapshot()
            .with("name", account.getName() == null ? account.getNameCode() : account.getName())
            .with("type", account.getType())
            .with("active", account.isActive())
            .with("startingBalance", account.getStartingBalance())
            .with("startingDate", account.getStartingDate());
    }

    private static void addAmounts(DocumentSnapshot snapshot, BigDecimal subtotal, BigDecimal discount, BigDecimal itbis,
            SaleTaxes taxes, BigDecimal total) {
        snapshot.with("subtotal", subtotal)
            .withPositive("discount", discount)
            .with("itbis", itbis)
            .withPositive("selectiveTax", taxes.selectiveTax())
            .withPositive("otherTaxes", taxes.otherTaxes())
            .withPositive("legalTip", taxes.legalTip())
            .with("total", total);
    }

    private static DocumentSnapshot addLines(DocumentSnapshot snapshot, List<InvoiceLine> lines) {
        lines.forEach(line -> snapshot.withLine("lines", line.getProductId(), describe(line)));
        return snapshot;
    }

    private static LineDescription describe(InvoiceLine line) {
        return new LineDescription(line.getProductName()).quantity(line.getQuantity(), line.getUnitPrice())
            .originalPrice(line.getOriginalPrice()).discount(line.getDiscountPercent()).itbis(line.isItbisExempt() ? null : line.getItbisRate()).lot(line.getLot())
            .serials(line.getSerials());
    }
}
