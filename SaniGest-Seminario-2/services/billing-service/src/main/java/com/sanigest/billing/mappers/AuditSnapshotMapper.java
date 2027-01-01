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

import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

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
            .with("credited", positiveOrNull(invoice.getCredited()))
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
            .with("refunded", positiveOrNull(note.getRefunded()))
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
            .with("isrWithheld", positiveOrNull(payment.getIsrWithheld()))
            .with("itbisWithheld", positiveOrNull(payment.getItbisWithheld()))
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
            .with("discount", positiveOrNull(discount))
            .with("itbis", itbis)
            .with("selectiveTax", positiveOrNull(taxes.selectiveTax()))
            .with("otherTaxes", positiveOrNull(taxes.otherTaxes()))
            .with("legalTip", positiveOrNull(taxes.legalTip()))
            .with("total", total);
    }

    /**
     * One field per line, by its product and not by its position: removing the first line does not change the others. The
     * second line of the same product is {@code lines.<productId>.2}.
     */
    private static DocumentSnapshot addLines(DocumentSnapshot snapshot, List<InvoiceLine> lines) {
        Map<UUID, Integer> repeated = new HashMap<>();
        for (var line : lines) {
            int occurrence = repeated.merge(line.getProductId(), 1, Integer::sum);
            snapshot.with("lines." + line.getProductId() + (occurrence == 1 ? "" : "." + occurrence), describe(line));
        }
        return snapshot;
    }

    /**
     * {@code Office chair | 10 x 5000.00 | -5% | +18% | L-204}: product, quantity and price, discount, ITBIS, and lot and
     * serials, without words to translate. What the line does not have is left out.
     */
    private static String describe(InvoiceLine line) {
        var text = new StringBuilder(line.getProductName()).append(" | ").append(toPlainText(line.getQuantity()))
            .append(" x ").append(line.getUnitPrice().toPlainString());
        if (line.getDiscountPercent().signum() != 0) {
            text.append(" | -").append(toPlainText(line.getDiscountPercent())).append('%');
        }
        if (!line.isItbisExempt()) text.append(" | +").append(toPlainText(line.getItbisRate())).append('%');
        if (line.getLot() != null) text.append(" | ").append(line.getLot());
        if (!line.getSerials().isEmpty()) text.append(" | ").append(String.join(", ", line.getSerials()));
        return text.toString();
    }

    /** The same before saving it and after reading it, when the database adds decimals. */
    private static String toPlainText(BigDecimal number) {
        return number.stripTrailingZeros().toPlainString();
    }

    /** An amount that a document does not have is not told as 0.00. */
    private static BigDecimal positiveOrNull(BigDecimal amount) {
        return amount == null || amount.signum() == 0 ? null : amount;
    }
}
