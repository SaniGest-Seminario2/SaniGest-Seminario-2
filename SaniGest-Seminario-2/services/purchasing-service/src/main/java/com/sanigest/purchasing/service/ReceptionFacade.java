package com.sanigest.purchasing.service;

import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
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
 * Autoriza las recepciones: verlas exige {@code PURCHASES_READ}; registrarlas, {@code PURCHASES_UPDATE}. Las llamadas
 * remotas (permisos y actor) se hacen fuera de la transacción de {@link ReceptionService}.
 */
@Component
public class ReceptionFacade {

    static final String DUPLICATE_SUBMISSION = "La recepción ya se está registrando; recargue la compra";

    private final CurrentUserResolver currentUser;
    private final CompanyPermissionClient permissions;
    private final ReceptionService service;
    private final BusinessCalendar calendar;

    public ReceptionFacade(CurrentUserResolver currentUser, CompanyPermissionClient permissions, ReceptionService service,
            BusinessCalendar calendar) {
        this.currentUser = currentUser;
        this.permissions = permissions;
        this.service = service;
        this.calendar = calendar;
    }

    public PurchaseReceptions list(long companyId, UUID purchaseId, String authorization) {
        permissions.requirePermission(companyId, PurchasingPermission.PURCHASES_READ.name(), authorization);
        return service.list(companyId, purchaseId);
    }

    /**
     * Una clave ya usada devuelve la recepción existente sin volver a validar. Si dos envíos con la misma clave compiten,
     * el segundo devuelve la del primero.
     */
    public ReceptionResult register(RegisterReceptionCommand command, String authorization) {
        var actor = currentUser.resolve(authorization);
        var closedMonths = permissions.requirePermission(command.companyId(), PurchasingPermission.PURCHASES_UPDATE.name(), authorization);
        var existing = service.findByIdempotencyKey(command.companyId(), command.idempotencyKey());
        if (existing.isPresent()) {
            return existing.get();
        }
        closedMonths.requireOpen("receptionDate", command.receptionDate());
        String author = actor.displayName() == null ? PayableFacade.UNKNOWN_AUTHOR : actor.displayName();
        try {
            return service.register(command, actor.userId(), author, calendar.today());
        } catch (DuplicateIdempotencyKeyException e) {
            return service.findByIdempotencyKey(command.companyId(), command.idempotencyKey())
                .orElseThrow(() -> new ServiceException(ErrorCode.ALREADY_EXISTS, DUPLICATE_SUBMISSION));
        }
    }
}
