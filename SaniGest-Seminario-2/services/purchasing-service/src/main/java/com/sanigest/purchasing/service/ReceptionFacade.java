package com.sanigest.purchasing.service;

import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.purchasing.client.CatalogProductClient;
import com.sanigest.purchasing.client.CompanyPermissionClient;
import com.sanigest.purchasing.client.CurrentUserResolver;
import com.sanigest.purchasing.config.BusinessCalendar;
import com.sanigest.purchasing.dtos.PurchaseReceptions;
import com.sanigest.purchasing.dtos.ReceptionResult;
import com.sanigest.purchasing.dtos.RegisterReceptionCommand;
import com.sanigest.purchasing.enums.PurchasingPermission;

import java.util.UUID;

import org.springframework.stereotype.Component;

/**
 * Authorizes the receipts of goods: viewing them requires {@code PURCHASES_READ}; recording them,
 * {@code PURCHASES_UPDATE}. The remote calls (permissions and actor) are made outside {@link ReceptionService}'s
 * transaction.
 */
@Component
public class ReceptionFacade {

    static final String DUPLICATE_SUBMISSION = "La recepción ya se está registrando; recarga la compra";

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
        UUID requested = command.warehouseId() != null ? command.warehouseId()
            : service.warehouseOf(command.companyId(), command.purchaseId()).orElse(null);
        var complete = command.withWarehouse(products.warehouse(command.companyId(), requested, authorization));
        String author = actor.displayName() == null ? PayableFacade.UNKNOWN_AUTHOR : actor.displayName();
        try {
            return service.register(complete, actor.userId(), author, calendar.today());
        } catch (DuplicateIdempotencyKeyException e) {
            return service.findByIdempotencyKey(command.companyId(), command.idempotencyKey())
                .orElseThrow(() -> new ServiceException(ErrorCode.ALREADY_EXISTS, DUPLICATE_SUBMISSION));
        }
    }
}
