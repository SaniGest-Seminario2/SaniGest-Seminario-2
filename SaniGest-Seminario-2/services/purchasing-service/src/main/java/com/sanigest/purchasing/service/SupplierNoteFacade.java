package com.sanigest.purchasing.service;

import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.purchasing.client.CatalogProductClient;
import com.sanigest.purchasing.client.CompanyPermissionClient;
import com.sanigest.purchasing.client.CurrentUserResolver;
import com.sanigest.purchasing.config.BusinessCalendar;
import com.sanigest.purchasing.dtos.RegisterSupplierNoteCommand;
import com.sanigest.purchasing.dtos.SupplierNotes;
import com.sanigest.purchasing.entity.SupplierNote;

import java.util.UUID;

import org.springframework.stereotype.Component;

/**
 * Authorizes the supplier notes with the permissions of the document's type: viewing them requires the read one; recording
 * them, the edit one ({@code PURCHASES_*} in purchases and assets, {@code EXPENSES_*} in expenses). The remote calls are made
 * outside {@link SupplierNoteService}'s transaction.
 */
@Component
public class SupplierNoteFacade {

    static final String DUPLICATE_SUBMISSION = "La nota ya se está registrando; recarga la operación";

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
        var grant = permissions.grant(command.companyId(), PurchaseFacade.UPDATE_PERMISSIONS, authorization);
        if (grant.permissions().isEmpty()) throw PurchaseFacade.denied();
        var purchase = purchaseService.get(command.companyId(), command.purchaseId());
        if (!grant.permissions().contains(purchase.getType().updatePermission().name())) throw PurchaseFacade.denied();
        var existing = service.findByIdempotencyKey(command.companyId(), command.idempotencyKey());
        if (existing.isPresent()) return existing.get();
        grant.closedMonths().requireOpen("noteDate", command.noteDate());
        var complete = command.returned().isEmpty() ? command : command.withStock(products.warehouse(
            command.companyId(), command.warehouseId() != null ? command.warehouseId() : purchase.getWarehouseId(),
            authorization), grant.allowNegativeStock());
        String author = actor.displayName() == null ? PayableFacade.UNKNOWN_AUTHOR : actor.displayName();
        try {
            return service.register(complete, actor.userId(), author, calendar.today());
        } catch (DuplicateIdempotencyKeyException e) {
            return service.findByIdempotencyKey(command.companyId(), command.idempotencyKey())
                .orElseThrow(() -> new ServiceException(ErrorCode.ALREADY_EXISTS, DUPLICATE_SUBMISSION));
        }
    }
}
