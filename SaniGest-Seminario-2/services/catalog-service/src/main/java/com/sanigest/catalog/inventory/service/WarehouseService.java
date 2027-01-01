package com.sanigest.catalog.inventory.service;

import com.sanigest.catalog.inventory.dtos.command.SaveWarehouseCommand;
import com.sanigest.catalog.inventory.dtos.view.Warehouse;
import com.sanigest.catalog.inventory.exceptions.WarehouseErrors;
import com.sanigest.catalog.inventory.messaging.outbox.StockAuditOutbox;
import com.sanigest.catalog.inventory.policy.WarehousePolicy;
import com.sanigest.catalog.inventory.repository.WarehouseRepository;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class WarehouseService {

    private final WarehouseRepository warehouses;
    private final StockAuditOutbox auditOutbox;

    public WarehouseService(WarehouseRepository warehouses, StockAuditOutbox auditOutbox) {
        this.warehouses = warehouses;
        this.auditOutbox = auditOutbox;
    }

    /**
     * The warehouse of an operation about to be done. It must run in its transaction: until it ends, the warehouse
     * cannot be deactivated.
     *
     * @param warehouseId {@code null}: the default one
     * @throws ServiceException INVALID_ARGUMENT in {@code warehouseId} if it is not the company's or is inactive
     */
    @Transactional
    public UUID resolve(long companyId, UUID warehouseId) {
        if (warehouseId == null) {
            return warehouses.defaultOf(companyId);
        }
        var warehouse = warehouses.findForShare(companyId, warehouseId)
            .orElseThrow(() -> new ServiceException(ErrorCode.INVALID_ARGUMENT, WarehouseErrors.FOREIGN));
        if (!warehouse.active()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, WarehouseErrors.INACTIVE);
        }
        return warehouseId;
    }

    /** Like {@link #resolve}, for a service about to store it in a document. */
    @Transactional
    public Warehouse get(long companyId, UUID warehouseId) {
        return warehouses.findForShare(companyId, resolve(companyId, warehouseId)).orElseThrow();
    }

    @Transactional
    public List<Warehouse> list(long companyId) {
        warehouses.defaultOf(companyId);
        return warehouses.list(companyId);
    }

    @Transactional
    public Warehouse create(SaveWarehouseCommand values, UUID actorId) {
        // The first one of a company is always the default one.
        warehouses.defaultOf(values.companyId());
        UUID id = UUID.randomUUID();
        requireUniqueCode(() -> warehouses.insert(id, values));
        var created = warehouses.findForShare(values.companyId(), id).orElseThrow();
        auditOutbox.appendCreated(created, actorId);
        return created;
    }

    /** @throws ServiceException NOT_FOUND, ALREADY_EXISTS if the version is not the current one, or INVALID_ARGUMENT */
    @Transactional
    public Warehouse update(UUID id, SaveWarehouseCommand values, long expectedVersion, UUID actorId) {
        var all = warehouses.lockAll(values.companyId());
        var current = all.stream().filter(warehouse -> warehouse.id().equals(id)).findFirst()
            .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, WarehouseErrors.NOT_FOUND));
        if (current.version() != expectedVersion) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, WarehouseErrors.VERSION_CONFLICT);
        }
        WarehousePolicy.checkChange(current, values, warehouses.inUse(id, OffsetDateTime.now(ZoneOffset.UTC)));
        if (values.isDefault() && !current.isDefault()) {
            warehouses.clearDefault(values.companyId());
        }
        requireUniqueCode(() -> warehouses.update(id, values));
        // Making one the default also changes the one that was.
        all.forEach(before -> auditOutbox.appendUpdated(before,
            warehouses.findForShare(values.companyId(), before.id()).orElseThrow(), actorId));
        return warehouses.findForShare(values.companyId(), id).orElseThrow();
    }

    /** The unique indexes are the guarantee, also between two simultaneous creations. */
    private static void requireUniqueCode(Runnable write) {
        try {
            write.run();
        } catch (DataIntegrityViolationException exception) {
            String cause = String.valueOf(exception.getMostSpecificCause().getMessage());
            if (cause.contains("uk_warehouses_company_code")) {
                throw new ServiceException(ErrorCode.INVALID_ARGUMENT, WarehouseErrors.DUPLICATE_CODE);
            }
            if (cause.contains("uk_warehouses_company_name")) {
                throw new ServiceException(ErrorCode.INVALID_ARGUMENT, WarehouseErrors.DUPLICATE_NAME);
            }
            throw exception;
        }
    }
}
