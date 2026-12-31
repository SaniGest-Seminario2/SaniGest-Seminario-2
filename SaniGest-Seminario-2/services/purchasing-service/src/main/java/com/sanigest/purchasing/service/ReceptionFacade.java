package com.sanigest.purchasing.service;

import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.purchasing.client.CatalogProductClient;
import com.sanigest.purchasing.client.CompanyPermissionClient;
import com.sanigest.purchasing.client.CurrentUserResolver;
import com.sanigest.purchasing.config.BusinessCalendar;
import com.sanigest.purchasing.dtos.CatalogProduct;
import com.sanigest.purchasing.dtos.PurchaseReceptions;
import com.sanigest.purchasing.dtos.ReceptionResult;
import com.sanigest.purchasing.dtos.RegisterReceptionCommand;
import com.sanigest.purchasing.enums.PurchasingPermission;
import com.sanigest.purchasing.policy.ReceptionPolicy;
import com.sanigest.validation.SerialNumbers;
import com.sanigest.validation.ValidationErrors;

import java.util.HashMap;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Component;

/**
 * Authorizes the receipts of goods: viewing them requires {@code PURCHASES_READ}; recording them,
 * {@code PURCHASES_UPDATE}. The remote calls (permissions and actor) are made outside {@link ReceptionService}'s
 * transaction.
 */
@Component
public class ReceptionFacade {

    static final String DUPLICATE_SUBMISSION = "The reception is already being recorded";
    static final String LOT_NOT_TRACKED = "lotNotTracked";
    static final String SERIAL_NOT_TRACKED = "serialNotTracked";

    private final CurrentUserResolver currentUser;
    private final CompanyPermissionClient permissions;
    private final CatalogProductClient products;
    private final ReceptionService service;
    private final BusinessCalendar calendar;

    public ReceptionFacade(CurrentUserResolver currentUser, CompanyPermissionClient permissions,
            CatalogProductClient products, ReceptionService service, BusinessCalendar calendar) {
        this.currentUser = currentUser;
        this.permissions = permissions;
        this.products = products;
        this.service = service;
        this.calendar = calendar;
    }

    public PurchaseReceptions list(long companyId, UUID purchaseId, String authorization) {
        permissions.requirePermission(companyId, PurchasingPermission.PURCHASES_READ.name(), authorization);
        return service.list(companyId, purchaseId);
    }

    /**
     * An already used key returns the existing receipt without validating again. If two submissions with the same key
     * compete, the second returns the first one's.
     */
    public ReceptionResult register(RegisterReceptionCommand command, String authorization) {
        var actor = currentUser.resolve(authorization);
        var closedMonths = permissions.requirePermission(command.companyId(), PurchasingPermission.PURCHASES_UPDATE.name(), authorization);
        var existing = service.findByIdempotencyKey(command.companyId(), command.idempotencyKey());
        if (existing.isPresent()) {
            return existing.get();
        }
        closedMonths.requireOpen("receptionDate", command.receptionDate());
        requireLotsAndSerials(command, authorization);
        UUID requested = command.warehouseId() != null ? command.warehouseId()
            : service.warehouseOf(command.companyId(), command.purchaseId()).orElse(null);
        var complete = command.withWarehouse(products.warehouse(command.companyId(), requested, authorization));
        String author = actor.displayName();
        try {
            return service.register(complete, actor.userId(), author, calendar.today());
        } catch (DuplicateIdempotencyKeyException e) {
            return service.findByIdempotencyKey(command.companyId(), command.idempotencyKey())
                .orElseThrow(() -> new ServiceException(ErrorCode.ALREADY_EXISTS, DUPLICATE_SUBMISSION));
        }
    }

    /**
     * What arrives of a product controlled by lot says its lot, and only that; of one with serial numbers, one for each unit that is
     * not in stock already.
     */
    private void requireLotsAndSerials(RegisterReceptionCommand command, String authorization) {
        var errors = new ValidationErrors();
        var found = new HashMap<UUID, Optional<CatalogProduct>>();
        for (int i = 0; i < command.lines().size(); i++) {
            var line = command.lines().get(i);
            var product = found.computeIfAbsent(line.productId(), id -> products.find(command.companyId(), id, authorization));
            boolean needed = product.map(CatalogProduct::byLot).orElse(false);
            if (needed && line.lot() == null) errors.reject("lines[" + i + "].lot", ReceptionPolicy.LOT_REQUIRED);
            if (!needed && line.lot() != null) errors.reject("lines[" + i + "].lot", LOT_NOT_TRACKED);
            if (product.map(CatalogProduct::serialized).orElse(false)) {
                SerialNumbers.requireOnePerUnit(line.quantity(), line.serials(), "lines[" + i + "].", errors);
                if (line.serials().isEmpty()) continue;
                var stocked = products.stockedSerials(command.companyId(), line.productId(), line.serials(), authorization);
                for (String serial : stocked.keySet()) {
                    errors.reject("lines[" + i + "].serials", "serialAlreadyInStock(serial=" + serial + ")");
                }
            } else if (!line.serials().isEmpty()) {
                errors.reject("lines[" + i + "].serials", SERIAL_NOT_TRACKED);
            }
        }
        if (errors.hasErrors()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
        }
    }
}
