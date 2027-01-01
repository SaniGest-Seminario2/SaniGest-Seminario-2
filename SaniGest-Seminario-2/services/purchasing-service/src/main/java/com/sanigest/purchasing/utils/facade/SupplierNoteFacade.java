package com.sanigest.purchasing.utils.facade;

import com.sanigest.authorization.client.CompanyPermissionClient;
import com.sanigest.authorization.client.CurrentUserResolver;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.purchasing.client.CatalogProductClient;
import com.sanigest.purchasing.dtos.command.RegisterSupplierNoteCommand;
import com.sanigest.purchasing.dtos.view.SupplierNotes;
import com.sanigest.purchasing.entity.SupplierNote;
import com.sanigest.purchasing.exceptions.DuplicateIdempotencyKeyException;
import com.sanigest.purchasing.exceptions.PurchaseErrors;
import com.sanigest.purchasing.exceptions.SupplierNoteErrors;
import com.sanigest.purchasing.service.PurchaseService;
import com.sanigest.purchasing.service.SupplierNoteService;
import com.sanigest.purchasing.utils.time.BusinessCalendar;
import com.sanigest.validation.ValidationErrors;

import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Component;

/**
 * Authorizes the supplier notes with the permissions of the document's type: viewing them requires the read one; recording
 * them, the edit one ({@code PURCHASES_*} in purchases and assets, {@code EXPENSES_*} in expenses). The remote calls are made
 * outside {@link SupplierNoteService}'s transaction.
 */
@Component
public class SupplierNoteFacade {

    private final CurrentUserResolver currentUser;
    private final CompanyPermissionClient permissions;
    private final CatalogProductClient products;
    private final PurchaseFacade purchases;
    private final PurchaseService purchaseService;
    private final SupplierNoteService service;
    private final BusinessCalendar calendar;

    public SupplierNoteFacade(CurrentUserResolver currentUser, CompanyPermissionClient permissions,
            CatalogProductClient products, PurchaseFacade purchases, PurchaseService purchaseService, SupplierNoteService service, BusinessCalendar calendar) {
        this.currentUser = currentUser;
        this.permissions = permissions;
        this.products = products;
        this.purchases = purchases;
        this.purchaseService = purchaseService;
        this.service = service;
        this.calendar = calendar;
    }

    public SupplierNotes list(long companyId, UUID purchaseId, String authorization) {
        // The record already checks the read permission of its type.
        purchases.get(companyId, purchaseId, authorization);
        return service.list(companyId, purchaseId);
    }

    /**
     * An already used key returns the existing note without validating again. Without any edit permission it answers before
     * looking up the document: it is not revealed whether it exists.
     */
    public SupplierNote register(RegisterSupplierNoteCommand command, String authorization) {
        var actor = currentUser.resolve(authorization);
        var grant = permissions.requestGrant(command.companyId(), PurchaseFacade.UPDATE_PERMISSIONS, authorization);
        if (grant.permissions().isEmpty()) throw PurchaseErrors.denied();
        var purchase = purchaseService.get(command.companyId(), command.purchaseId());
        if (!grant.permissions().contains(purchase.getType().updatePermission().name())) throw PurchaseErrors.denied();
        var existing = service.findByIdempotencyKey(command.companyId(), command.idempotencyKey());
        if (existing.isPresent()) return existing.get();
        grant.closedMonths().requireOpen("noteDate", command.noteDate());
        var complete = command.returned().isEmpty() ? command : command.withStock(products.requireWarehouse(
            command.companyId(), command.warehouseId() != null ? command.warehouseId() : purchase.getWarehouseId(),
            authorization), grant.allowNegativeStock());
        requireSerials(complete, authorization);
        String author = actor.displayName();
        try {
            return service.register(complete, actor.userId(), author, calendar.today());
        } catch (DuplicateIdempotencyKeyException exception) {
            return service.findByIdempotencyKey(command.companyId(), command.idempotencyKey())
                .orElseThrow(() -> new ServiceException(ErrorCode.ALREADY_EXISTS, SupplierNoteErrors.DUPLICATE_SUBMISSION));
        }
    }

    /** The serial numbers returned are in the warehouse they leave from: neither sold nor sent to another one. */
    private void requireSerials(RegisterSupplierNoteCommand command, String authorization) {
        var errors = new ValidationErrors();
        for (int i = 0; i < command.returned().size(); i++) {
            var line = command.returned().get(i);
            if (line.serials().isEmpty()) continue;
            var stocked = products.stockedSerials(command.companyId(), line.productId(), line.serials(), authorization);
            for (String serial : line.serials()) {
                if (!stocked.getOrDefault(serial, Optional.empty()).equals(Optional.of(command.warehouseId()))) {
                    errors.reject("returned[" + i + "].serials", "serialNotAvailable(serial=" + serial + ")");
                }
            }
        }
        if (errors.hasErrors()) throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
    }
}
