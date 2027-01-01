package com.sanigest.catalog.inventory.service;

import com.sanigest.catalog.inventory.dtos.command.RevalueStockCommand;
import com.sanigest.catalog.inventory.dtos.view.StockEntry;
import com.sanigest.catalog.inventory.dtos.view.StockRevaluation;
import com.sanigest.catalog.inventory.exceptions.StockAdjustmentErrors;
import com.sanigest.catalog.inventory.exceptions.StockRevaluationErrors;
import com.sanigest.catalog.inventory.messaging.outbox.StockAuditOutbox;
import com.sanigest.catalog.inventory.messaging.outbox.StockValueOutbox;
import com.sanigest.catalog.inventory.repository.StockLevelRepository;
import com.sanigest.catalog.inventory.repository.StockRevaluationRepository;
import com.sanigest.catalog.inventory.repository.WarehouseRepository;
import com.sanigest.catalog.inventory.utils.calculator.InventoryValue;
import com.sanigest.catalog.repository.ProductRepository;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Corrects what each unit of a product's stock is worth. It is the only way to do it: editing the cost in the record does not
 * revalue what there is. It keeps who did it and why, and does not change the units.
 */
@Service
public class StockRevaluationService {

    private final StockRevaluationRepository revaluations;
    private final ProductRepository products;
    private final StockLedger ledger;
    private final StockLevelRepository levels;
    private final WarehouseRepository warehouses;
    private final StockValueOutbox valued;
    private final StockAuditOutbox auditOutbox;

    public StockRevaluationService(StockRevaluationRepository revaluations, ProductRepository products,
        StockLedger ledger,
            StockLevelRepository levels, WarehouseRepository warehouses, StockValueOutbox valued,
            StockAuditOutbox auditOutbox) {
        this.revaluations = revaluations;
        this.products = products;
        this.ledger = ledger;
        this.levels = levels;
        this.warehouses = warehouses;
        this.valued = valued;
        this.auditOutbox = auditOutbox;
    }

    /** What was sold without having it (negative stock) is corrected by the purchase that covers it, not here. */
    @Transactional
    public StockRevaluation revalue(RevalueStockCommand command, UUID actorId) {
        long companyId = command.companyId();
        // A company's revaluations go one at a time: two submissions with the same key do not cross.
        products.lock("stock-revaluation-" + companyId);
        var existing = revaluations.find(companyId, command.idempotencyKey());
        if (existing.isPresent()) {
            return existing.get();
        }
        UUID defaultWarehouseId = warehouses.defaultOf(companyId);
        if (levels.lock(companyId, command.productId(), defaultWarehouseId).isEmpty()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "productId: " + StockAdjustmentErrors.NOT_TRACKED);
        }
        InventoryValue before = levels.findInventoryValue(command.productId());
        if (before.quantity().signum() <= 0) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, StockRevaluationErrors.NO_STOCK);
        }
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        UUID id = UUID.randomUUID();
        String number = revaluations.nextNumber(companyId);
        var posted = ledger.revalue(command, new StockEntry.Document(id, number, null, null), defaultWarehouseId, now,
            now.atOffset(ZoneOffset.UTC));
        InventoryValue after = posted.getLast().change().after();
        if (after.value().compareTo(before.value()) == 0) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, StockRevaluationErrors.NO_CHANGE);
        }
        valued.appendValuation(posted);
        var revaluation = new StockRevaluation(id, number, command.productId(), before.average(), after.average(), before.value(),
            after.value(), now);
        revaluations.insert(revaluation, command, actorId);
        auditOutbox.appendRevalued(products.findByCompanyIdAndId(companyId, command.productId()).orElseThrow(), revaluation,
            command.reason(), actorId);
        return revaluation;
    }
}
