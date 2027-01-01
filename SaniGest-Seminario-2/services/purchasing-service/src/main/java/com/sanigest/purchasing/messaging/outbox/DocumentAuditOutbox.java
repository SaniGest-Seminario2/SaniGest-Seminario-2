package com.sanigest.purchasing.messaging.outbox;

import com.sanigest.contract.audit.event.DocumentAuditedEvent.Action;
import com.sanigest.contract.audit.event.DocumentAuditedEvent.Data;
import com.sanigest.contract.audit.event.DocumentAuditedEvent.DocumentType;
import com.sanigest.contract.audit.event.DocumentSnapshot;
import com.sanigest.outbox.service.DocumentAuditWriter;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.entity.PurchaseReception;
import com.sanigest.purchasing.entity.Supplier;
import com.sanigest.purchasing.entity.SupplierNote;
import com.sanigest.purchasing.entity.SupplierPayment;
import com.sanigest.purchasing.enums.status.PurchaseStatus;
import com.sanigest.purchasing.enums.type.SupplierNoteKind;
import com.sanigest.purchasing.mappers.AuditSnapshotMapper;

import java.util.UUID;

import org.springframework.stereotype.Component;

/**
 * Records who did what to the documents of purchases and payments, for the company's audit log. Call each method within the
 * transaction that makes the change. {@code before} is {@link AuditSnapshotMapper}'s, taken before changing the entity.
 * <p>
 * An operation that touches two documents leaves one record in each: a payment, in the payment and in its purchase.
 */
@Component
public class DocumentAuditOutbox {

    private final DocumentAuditWriter writer;

    public DocumentAuditOutbox(DocumentAuditWriter writer) {
        this.writer = writer;
    }

    /** {@code ISSUED} if it was registered at once. */
    public void appendCreated(Purchase purchase, UUID actorId) {
        append(issuedOr(purchase, Action.CREATED), purchase, DocumentSnapshot.empty(), AuditSnapshotMapper.of(purchase), null,
            actorId);
    }

    /** {@code ISSUED} if the draft was registered. */
    public void appendUpdated(DocumentSnapshot before, Purchase purchase, UUID actorId) {
        append(issuedOr(purchase, Action.UPDATED), purchase, before, AuditSnapshotMapper.of(purchase), null, actorId);
    }

    public void appendDeleted(Purchase purchase, UUID actorId) {
        append(Action.DELETED, purchase, AuditSnapshotMapper.of(purchase), DocumentSnapshot.empty(), null, actorId);
    }

    /** @param before {@link AuditSnapshotMapper#ofReceptionStatus} */
    public void appendReceived(DocumentSnapshot before, Purchase purchase, PurchaseReception reception, UUID actorId) {
        append(Action.UPDATED, purchase, before, AuditSnapshotMapper.of(reception, purchase), null, actorId);
    }

    /** @param before {@link AuditSnapshotMapper#ofBalance} */
    public void appendPaid(DocumentSnapshot before, Purchase purchase, SupplierPayment payment, UUID actorId) {
        append(Action.CREATED, DocumentType.SUPPLIER_PAYMENT, payment.getCompanyId(), payment.getId(), payment.getNumber(),
            null, DocumentSnapshot.empty(), AuditSnapshotMapper.of(payment, purchase), actorId);
        append(Action.PAID, purchase, before,
            AuditSnapshotMapper.ofBalance(purchase).with("paymentNumber", payment.getNumber()), null, actorId);
    }

    /**
     * A debit note does not credit the purchase: it is an {@code UPDATED}.
     *
     * @param before {@link AuditSnapshotMapper#ofBalance}
     */
    public void appendNote(DocumentSnapshot before, Purchase purchase, SupplierNote note, UUID actorId) {
        append(Action.CREATED, DocumentType.SUPPLIER_NOTE, note.getCompanyId(), note.getId(), note.getNumber(),
            note.getReason(), DocumentSnapshot.empty(), AuditSnapshotMapper.of(note, purchase), actorId);
        append(note.getKind() == SupplierNoteKind.CREDIT ? Action.CREDITED : Action.UPDATED, purchase, before,
            AuditSnapshotMapper.ofBalance(purchase).with("supplierNoteNumber", note.getNumber()), note.getReason(), actorId);
    }

    public void appendCreated(Supplier supplier, UUID actorId) {
        append(Action.CREATED, DocumentSnapshot.empty(), supplier, actorId);
    }

    public void appendUpdated(DocumentSnapshot before, Supplier supplier, UUID actorId) {
        append(Action.UPDATED, before, supplier, actorId);
    }

    private static Action issuedOr(Purchase purchase, Action action) {
        return purchase.getStatus() == PurchaseStatus.REGISTERED ? Action.ISSUED : action;
    }

    private void append(Action action, DocumentSnapshot before, Supplier supplier, UUID actorId) {
        append(action, DocumentType.SUPPLIER, supplier.getCompanyId(), supplier.getId(), supplier.getName(), null, before,
            AuditSnapshotMapper.of(supplier), actorId);
    }

    private void append(Action action, Purchase purchase, DocumentSnapshot before, DocumentSnapshot after, String reason,
            UUID actorId) {
        append(action, DocumentType.PURCHASE, purchase.getCompanyId(), purchase.getId(), purchase.getNumber(), reason, before,
            after, actorId);
    }

    private void append(Action action, DocumentType type, long companyId, UUID id, String number, String reason,
            DocumentSnapshot before, DocumentSnapshot after, UUID actorId) {
        writer.append(new Data(companyId, actorId, action, type, id.toString(), number, reason, before.changesTo(after)));
    }
}
