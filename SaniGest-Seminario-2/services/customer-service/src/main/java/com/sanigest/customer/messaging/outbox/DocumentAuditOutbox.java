package com.sanigest.customer.messaging.outbox;

import com.sanigest.contract.audit.event.DocumentAuditedEvent.Action;
import com.sanigest.contract.audit.event.DocumentAuditedEvent.Data;
import com.sanigest.contract.audit.event.DocumentAuditedEvent.DocumentType;
import com.sanigest.contract.audit.event.DocumentSnapshot;
import com.sanigest.customer.entity.Customer;
import com.sanigest.customer.mappers.AuditSnapshotMapper;
import com.sanigest.outbox.service.DocumentAuditWriter;

import java.util.UUID;

import org.springframework.stereotype.Component;

/**
 * Records who did what to a customer, for the company's audit log. Call each method within the transaction that makes the
 * change.
 */
@Component
public class DocumentAuditOutbox {

    private final DocumentAuditWriter writer;

    public DocumentAuditOutbox(DocumentAuditWriter writer) {
        this.writer = writer;
    }

    public void appendCreated(Customer customer, UUID actorId) {
        append(Action.CREATED, DocumentSnapshot.empty(), customer, actorId);
    }

    /** @param before {@link AuditSnapshotMapper}'s, taken before changing the customer */
    public void appendUpdated(DocumentSnapshot before, Customer customer, UUID actorId) {
        append(Action.UPDATED, before, customer, actorId);
    }

    private void append(Action action, DocumentSnapshot before, Customer customer, UUID actorId) {
        writer.append(new Data(customer.getCompanyId(), actorId, action, DocumentType.CUSTOMER, customer.getId().toString(),
            customer.getFullName(), null, before.changesTo(AuditSnapshotMapper.of(customer))));
    }
}
