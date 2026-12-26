package com.sanigest.purchasing.service;

import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.purchasing.client.CompanyPermissionClient;
import com.sanigest.purchasing.client.CurrentUserResolver;
import com.sanigest.purchasing.config.BusinessCalendar;
import com.sanigest.purchasing.dtos.RegisterSupplierNoteCommand;
import com.sanigest.purchasing.dtos.SupplierNotes;
import com.sanigest.purchasing.entity.SupplierNote;

import java.util.UUID;

import org.springframework.stereotype.Component;

/**
 * Autoriza las notas de proveedores con los permisos del tipo del registro: verlas exige el de lectura; registrarlas, el de
 * edición ({@code PURCHASES_*} en compras y activos, {@code EXPENSES_*} en gastos). Las llamadas remotas se hacen fuera de la
 * transacción de {@link SupplierNoteService}.
 */
@Component
public class SupplierNoteFacade {

    static final String DUPLICATE_SUBMISSION = "La nota ya se está registrando; recargue la operación";

    private final CurrentUserResolver currentUser;
    private final CompanyPermissionClient permissions;
    private final PurchaseFacade purchases;
    private final PurchaseService purchaseService;
    private final SupplierNoteService service;
    private final BusinessCalendar calendar;

    public SupplierNoteFacade(CurrentUserResolver currentUser, CompanyPermissionClient permissions, PurchaseFacade purchases,
            PurchaseService purchaseService, SupplierNoteService service, BusinessCalendar calendar) {
        this.currentUser = currentUser;
        this.permissions = permissions;
        this.purchases = purchases;
        this.purchaseService = purchaseService;
        this.service = service;
        this.calendar = calendar;
    }

    public SupplierNotes list(long companyId, UUID purchaseId, String authorization) {
        // La ficha ya comprueba el permiso de lectura de su tipo.
        purchases.get(companyId, purchaseId, authorization);
        return service.list(companyId, purchaseId);
    }

    /**
     * Una clave ya usada devuelve la nota existente sin volver a validar. Sin ningún permiso de edición se responde antes de
     * buscar el registro: no se revela si existe.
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
        String author = actor.displayName() == null ? PayableFacade.UNKNOWN_AUTHOR : actor.displayName();
        try {
            return service.register(command, actor.userId(), author, calendar.today());
        } catch (DuplicateIdempotencyKeyException e) {
            return service.findByIdempotencyKey(command.companyId(), command.idempotencyKey())
                .orElseThrow(() -> new ServiceException(ErrorCode.ALREADY_EXISTS, DUPLICATE_SUBMISSION));
        }
    }
}
