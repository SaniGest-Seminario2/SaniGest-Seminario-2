package com.sanigest.billing.messaging.outbox;

import com.sanigest.billing.entity.CreditNote;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.entity.ManualMovement;
import com.sanigest.billing.entity.MoneyAccount;
import com.sanigest.billing.entity.MovementSupport;
import com.sanigest.billing.entity.Payment;
import com.sanigest.billing.entity.Quote;
import com.sanigest.billing.entity.RecurringInvoice;
import com.sanigest.billing.enums.status.InvoiceStatus;
import com.sanigest.billing.mappers.AuditSnapshotMapper;
import com.sanigest.contract.audit.event.DocumentAuditedEvent.Action;
import com.sanigest.contract.audit.event.DocumentAuditedEvent.Data;
import com.sanigest.contract.audit.event.DocumentAuditedEvent.DocumentType;
import com.sanigest.contract.audit.event.DocumentSnapshot;
import com.sanigest.outbox.service.DocumentAuditWriter;

import java.util.UUID;

import org.springframework.stereotype.Component;

/**
 * Records who did what to the documents of sales and collections, for the company's audit log. Call each method within the
 * transaction that makes the change. {@code before} is {@link AuditSnapshotMapper}'s, taken before changing the entity;
 * {@code actorId} is {@code null} when the system did it.
 * <p>
 * An operation that touches two documents leaves one record in each: a credit note, in the note and in its invoice.
 */
@Component
public class DocumentAuditOutbox {

    private final DocumentAuditWriter writer;

    public DocumentAuditOutbox(DocumentAuditWriter writer) {
        this.writer = writer;
    }

    /** {@code ISSUED} if it was issued at once. */
    public void appendCreated(Invoice invoice, UUID actorId) {
        append(issuedOr(invoice, Action.CREATED), invoice, DocumentSnapshot.empty(), AuditSnapshotMapper.of(invoice), null,
            actorId);
    }

    /** {@code ISSUED} if the draft was issued, or a rejected invoice was issued again with another NCF. */
    public void appendUpdated(DocumentSnapshot before, Invoice invoice, UUID actorId) {
        append(issuedOr(invoice, Action.UPDATED), invoice, before, AuditSnapshotMapper.of(invoice), null, actorId);
    }

    public void appendDeleted(Invoice invoice, UUID actorId) {
        append(Action.DELETED, invoice, AuditSnapshotMapper.of(invoice), DocumentSnapshot.empty(), null, actorId);
    }

    /** @param before {@link AuditSnapshotMapper#ofBalance} */
    public void appendCredited(DocumentSnapshot before, Invoice invoice, CreditNote note, UUID actorId) {
        appendIssued(DocumentSnapshot.empty(), note, actorId);
        append(Action.CREDITED, invoice, before,
            AuditSnapshotMapper.ofBalance(invoice).with("creditNoteNumber", note.getNumber()), note.getReason(), actorId);
    }

    /** @param before {@link AuditSnapshotMapper#ofBalance} */
    public void appendPaid(DocumentSnapshot before, Invoice invoice, Payment payment, UUID actorId) {
        append(Action.CREATED, DocumentType.CUSTOMER_PAYMENT, payment.getCompanyId(), payment.getId(), payment.getNumber(),
            null, DocumentSnapshot.empty(), AuditSnapshotMapper.of(payment, invoice), actorId);
        append(Action.PAID, invoice, before,
            AuditSnapshotMapper.ofBalance(invoice).with("paymentNumber", payment.getNumber()), null, actorId);
    }

    /** When it is created, with nothing before, and when a rejected one is issued again with another NCF. */
    public void appendIssued(DocumentSnapshot before, CreditNote note, UUID actorId) {
        append(Action.ISSUED, DocumentType.CREDIT_NOTE, note.getCompanyId(), note.getId(), note.getNumber(), note.getReason(),
            before, AuditSnapshotMapper.of(note), actorId);
    }

    public void append(Action action, DocumentSnapshot before, Quote quote, UUID actorId) {
        append(action, DocumentType.QUOTE, quote.getCompanyId(), quote.getId(), quote.getNumber(), null, before,
            AuditSnapshotMapper.of(quote), actorId);
    }

    public void append(Action action, DocumentSnapshot before, RecurringInvoice recurring, UUID actorId) {
        append(action, DocumentType.RECURRING_INVOICE, recurring.getCompanyId(), recurring.getId(), null, null, before,
            AuditSnapshotMapper.of(recurring), actorId);
    }

    public void append(Action action, DocumentSnapshot before, MoneyAccount account, UUID actorId) {
        append(action, DocumentType.MONEY_ACCOUNT, account.getCompanyId(), account.getId(), account.getName(), null, before,
            AuditSnapshotMapper.of(account), actorId);
    }

    public void appendCreated(ManualMovement movement, UUID actorId) {
        append(Action.CREATED, movement, null, DocumentSnapshot.empty(), AuditSnapshotMapper.of(movement), actorId);
    }

    public void appendVoided(ManualMovement movement, UUID actorId) {
        var values = AuditSnapshotMapper.of(movement);
        append(Action.VOIDED, movement, movement.getVoidReason(), values, values, actorId);
    }

    /** The supporting document was attached or replaced. */
    public void appendSupport(DocumentSnapshot before, ManualMovement movement, MovementSupport support, UUID actorId) {
        append(Action.UPDATED, movement, null, before, AuditSnapshotMapper.of(support), actorId);
    }

    private static Action issuedOr(Invoice invoice, Action action) {
        return invoice.getStatus() == InvoiceStatus.ISSUED ? Action.ISSUED : action;
    }

    private void append(Action action, Invoice invoice, DocumentSnapshot before, DocumentSnapshot after, String reason,
            UUID actorId) {
        append(action, DocumentType.SALES_INVOICE, invoice.getCompanyId(), invoice.getId(), invoice.getNumber(), reason, before,
            after, actorId);
    }

    private void append(Action action, ManualMovement movement, String reason, DocumentSnapshot before,
            DocumentSnapshot after, UUID actorId) {
        append(action, DocumentType.MONEY_MOVEMENT, movement.getCompanyId(), movement.getId(), movement.getNumber(), reason,
            before, after, actorId);
    }

    private void append(Action action, DocumentType type, long companyId, UUID id, String number, String reason,
            DocumentSnapshot before, DocumentSnapshot after, UUID actorId) {
        writer.append(new Data(companyId, actorId, action, type, id.toString(), number, reason, before.changesTo(after)));
    }
}
