package com.sanigest.catalog.messaging.outbox;

import com.sanigest.catalog.entity.Product;
import com.sanigest.catalog.mappers.AuditSnapshotMapper;
import com.sanigest.contract.audit.event.DocumentAuditedEvent.Action;
import com.sanigest.contract.audit.event.DocumentAuditedEvent.Data;
import com.sanigest.contract.audit.event.DocumentAuditedEvent.DocumentType;
import com.sanigest.contract.audit.event.DocumentSnapshot;
import com.sanigest.outbox.service.DocumentAuditWriter;

import java.util.UUID;

import org.springframework.stereotype.Component;

/**
 * Records who did what to a product or service, for the company's audit log. Call each method within the transaction that makes
 * the change. What is done to its stock is recorded by the inventory.
 */
@Component
public class DocumentAuditOutbox {

    private final DocumentAuditWriter writer;

    public DocumentAuditOutbox(DocumentAuditWriter writer) {
        this.writer = writer;
    }

    /** @param after {@link AuditSnapshotMapper}'s. The stock it starts with is added here */
    public void appendCreated(Product product, DocumentSnapshot after, UUID actorId) {
        append(Action.CREATED, DocumentSnapshot.empty(), product,
            after.withPositive("initialStock", product.getCurrentStock()), actorId);
    }

    /** @param before {@link AuditSnapshotMapper}'s, taken before changing the product */
    public void appendUpdated(DocumentSnapshot before, DocumentSnapshot after, Product product, UUID actorId) {
        append(Action.UPDATED, before, product, after, actorId);
    }

    private void append(Action action, DocumentSnapshot before, Product product, DocumentSnapshot after, UUID actorId) {
        writer.append(new Data(product.getCompanyId(), actorId, action, DocumentType.PRODUCT, product.getId().toString(),
            product.getSku(), null, before.changesTo(after)));
    }
}
