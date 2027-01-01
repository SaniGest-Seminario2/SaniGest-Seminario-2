package com.sanigest.catalog.inventory.messaging.outbox;

import com.sanigest.catalog.entity.Product;
import com.sanigest.catalog.inventory.dtos.command.AdjustStockCommand;
import com.sanigest.catalog.inventory.dtos.view.StockAdjustment;
import com.sanigest.catalog.inventory.dtos.view.StockLevel;
import com.sanigest.catalog.inventory.dtos.view.StockRevaluation;
import com.sanigest.catalog.inventory.dtos.view.StockTransfer;
import com.sanigest.catalog.inventory.dtos.view.Warehouse;
import com.sanigest.catalog.inventory.enums.status.StockTransferStatus;
import com.sanigest.catalog.inventory.mappers.StockAuditSnapshotMapper;
import com.sanigest.contract.audit.event.DocumentAuditedEvent.Action;
import com.sanigest.contract.audit.event.DocumentAuditedEvent.Data;
import com.sanigest.contract.audit.event.DocumentAuditedEvent.DocumentType;
import com.sanigest.contract.audit.event.DocumentSnapshot;
import com.sanigest.outbox.service.DocumentAuditWriter;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Component;

/**
 * Records who did what to the documents of the inventory, for the company's audit log. Call each method within the transaction
 * that makes the change. A change of value or of limits is one of the product: it is recorded in it.
 */
@Component
public class StockAuditOutbox {

    private final DocumentAuditWriter writer;

    public StockAuditOutbox(DocumentAuditWriter writer) {
        this.writer = writer;
    }

    /** What the person wrote goes in the reason; the code of why, in {@code adjustmentReason}. */
    public void appendCreated(StockAdjustment adjustment, AdjustStockCommand command, UUID warehouseId,
            Map<UUID, String> productNames, UUID actorId) {
        append(Action.CREATED, DocumentType.STOCK_ADJUSTMENT, command.companyId(), adjustment.id(), adjustment.number(),
            command.notes(), StockAuditSnapshotMapper.ofExpected(command, productNames),
            StockAuditSnapshotMapper.ofCounted(command, warehouseId, productNames), actorId);
    }

    public void appendRevalued(Product product, StockRevaluation revaluation, String reason, UUID actorId) {
        append(Action.UPDATED, DocumentType.PRODUCT, product.getCompanyId(), product.getId(), product.getSku(), reason,
            StockAuditSnapshotMapper.ofPreviousValue(revaluation), StockAuditSnapshotMapper.of(revaluation), actorId);
    }

    /** @param before empty if the product had never been in that warehouse */
    public void appendUpdated(Optional<StockLevel> before, StockLevel after, long companyId, UUID actorId) {
        var previous = before.map(StockAuditSnapshotMapper::of).orElseGet(DocumentSnapshot::empty);
        var next = StockAuditSnapshotMapper.of(after);
        // The warehouse says where: on its own it is not a change.
        if (previous.changesTo(next).isEmpty()) return;
        append(Action.UPDATED, DocumentType.PRODUCT, companyId, after.productId(), after.sku(), null, previous,
            next.with("warehouseId", after.warehouseId()), actorId);
    }

    public void appendCreated(StockTransfer transfer, UUID actorId) {
        append(Action.CREATED, transfer, DocumentSnapshot.empty(), actorId);
    }

    /** An edit, or a step: it was sent, something arrived, it was closed or cancelled ({@code VOIDED}). */
    public void appendUpdated(StockTransfer before, StockTransfer after, UUID actorId) {
        append(after.status() == StockTransferStatus.CANCELLED ? Action.VOIDED : Action.UPDATED, after,
            StockAuditSnapshotMapper.of(before), actorId);
    }

    public void appendCreated(Warehouse warehouse, UUID actorId) {
        append(Action.CREATED, warehouse, DocumentSnapshot.empty(), actorId);
    }

    public void appendUpdated(Warehouse before, Warehouse after, UUID actorId) {
        append(Action.UPDATED, after, StockAuditSnapshotMapper.of(before), actorId);
    }

    private void append(Action action, StockTransfer transfer, DocumentSnapshot before, UUID actorId) {
        append(action, DocumentType.STOCK_TRANSFER, transfer.companyId(), transfer.id(), transfer.number(),
            transfer.closeReason(), before, StockAuditSnapshotMapper.of(transfer), actorId);
    }

    private void append(Action action, Warehouse warehouse, DocumentSnapshot before, UUID actorId) {
        append(action, DocumentType.WAREHOUSE, warehouse.companyId(), warehouse.id(), warehouse.code(), null, before,
            StockAuditSnapshotMapper.of(warehouse), actorId);
    }

    private void append(Action action, DocumentType type, long companyId, UUID id, String number, String reason,
            DocumentSnapshot before, DocumentSnapshot after, UUID actorId) {
        writer.append(new Data(companyId, actorId, action, type, id.toString(), number, reason, before.changesTo(after)));
    }
}
