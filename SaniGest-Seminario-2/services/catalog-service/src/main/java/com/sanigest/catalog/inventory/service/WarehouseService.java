package com.sanigest.catalog.inventory.service;

import com.sanigest.catalog.inventory.dtos.SaveWarehouseCommand;
import com.sanigest.catalog.inventory.dtos.Warehouse;
import com.sanigest.catalog.inventory.policy.WarehousePolicy;
import com.sanigest.catalog.inventory.repository.Warehouses;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class WarehouseService {

    public static final String NOT_FOUND = "El almacén no existe en la empresa";
    static final String FOREIGN = "warehouseId: El almacén no existe en la empresa";
    static final String INACTIVE = "warehouseId: El almacén está inactivo";
    static final String DUPLICATE_CODE = "code: Ya existe un almacén con ese código en la empresa";
    static final String DUPLICATE_NAME = "name: Ya existe un almacén con ese nombre en la empresa";
    static final String VERSION_CONFLICT = "El almacén fue modificado por otro usuario; recárgalo antes de guardar";

    private final Warehouses warehouses;

    public WarehouseService(Warehouses warehouses) {
        this.warehouses = warehouses;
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
        var warehouse = warehouses.use(companyId, warehouseId)
            .orElseThrow(() -> new ServiceException(ErrorCode.INVALID_ARGUMENT, FOREIGN));
        if (!warehouse.active()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, INACTIVE);
        }
        return warehouseId;
    }

    /** Like {@link #resolve}, for a service about to store it in a document. */
    @Transactional
    public Warehouse get(long companyId, UUID warehouseId) {
        return warehouses.use(companyId, resolve(companyId, warehouseId)).orElseThrow();
    }

    @Transactional
    public List<Warehouse> list(long companyId) {
        warehouses.defaultOf(companyId);
        return warehouses.list(companyId);
    }

    @Transactional
    public Warehouse create(SaveWarehouseCommand values) {
        // The first one of a company is always the default one.
        warehouses.defaultOf(values.companyId());
        UUID id = UUID.randomUUID();
        unique(() -> warehouses.insert(id, values));
        return warehouses.use(values.companyId(), id).orElseThrow();
    }

    /** @throws ServiceException NOT_FOUND, ALREADY_EXISTS if the version is not the current one, or INVALID_ARGUMENT */
    @Transactional
    public Warehouse update(UUID id, SaveWarehouseCommand values, long expectedVersion) {
        var current = warehouses.lockAll(values.companyId()).stream().filter(w -> w.id().equals(id)).findFirst()
            .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, NOT_FOUND));
        if (current.version() != expectedVersion) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, VERSION_CONFLICT);
        }
        WarehousePolicy.checkChange(current, values, warehouses.inUse(id, OffsetDateTime.now(ZoneOffset.UTC)));
        if (values.isDefault() && !current.isDefault()) {
            warehouses.clearDefault(values.companyId());
        }
        unique(() -> warehouses.update(id, values));
        return warehouses.use(values.companyId(), id).orElseThrow();
    }

    /** The unique indexes are the guarantee, also between two simultaneous creations. */
    private static void unique(Runnable write) {
        try {
            write.run();
        } catch (DataIntegrityViolationException e) {
            String cause = String.valueOf(e.getMostSpecificCause().getMessage());
            if (cause.contains("uk_warehouses_company_code")) {
                throw new ServiceException(ErrorCode.INVALID_ARGUMENT, DUPLICATE_CODE);
            }
            if (cause.contains("uk_warehouses_company_name")) {
                throw new ServiceException(ErrorCode.INVALID_ARGUMENT, DUPLICATE_NAME);
            }
            throw e;
        }
    }
}
