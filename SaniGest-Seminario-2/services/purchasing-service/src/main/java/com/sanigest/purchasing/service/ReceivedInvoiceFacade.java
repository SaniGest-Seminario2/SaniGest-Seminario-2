package com.sanigest.purchasing.service;

import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.purchasing.client.CompanyPermissionClient;
import com.sanigest.purchasing.client.CurrentUserResolver;
import com.sanigest.purchasing.client.SimulatedReceivedInvoiceProvider;
import com.sanigest.purchasing.config.BusinessCalendar;
import com.sanigest.purchasing.config.ElectronicReception;
import com.sanigest.purchasing.dtos.PageResult;
import com.sanigest.purchasing.dtos.ReceivedInvoiceQuery;
import com.sanigest.purchasing.dtos.ReceivedInvoiceView;
import com.sanigest.purchasing.enums.PurchasingPermission;
import com.sanigest.purchasing.enums.SimulatedInvoiceKind;

import java.util.UUID;
import java.util.function.Function;

import org.springframework.stereotype.Component;

/**
 * Identity and authorization, outside the transaction. Viewing requires {@code PURCHASES_READ}; responding and
 * simulating, {@code PURCHASES_CREATE}. Registering the purchase is a normal creation ({@link PurchaseFacade}), with
 * its type's permission.
 */
@Component
public class ReceivedInvoiceFacade {

    static final String NOT_SIMULATED = "La simulación no está disponible";

    private final CurrentUserResolver currentUser;
    private final CompanyPermissionClient permissions;
    private final ReceivedInvoiceService service;
    private final ElectronicReception reception;
    private final BusinessCalendar calendar;

    public ReceivedInvoiceFacade(CurrentUserResolver currentUser, CompanyPermissionClient permissions,
            ReceivedInvoiceService service, ElectronicReception reception, BusinessCalendar calendar) {
        this.currentUser = currentUser;
        this.permissions = permissions;
        this.service = service;
        this.reception = reception;
        this.calendar = calendar;
    }

    public <T> PageResult<T> list(ReceivedInvoiceQuery query, String authorization, Function<ReceivedInvoiceView, T> mapper) {
        permissions.requirePermission(query.companyId(), PurchasingPermission.PURCHASES_READ.name(), authorization);
        return service.list(query, mapper);
    }

    public ReceivedInvoiceView get(long companyId, UUID id, String authorization) {
        permissions.requirePermission(companyId, PurchasingPermission.PURCHASES_READ.name(), authorization);
        return service.get(companyId, id);
    }

    /** @param rejection reason for the rejection; {@code null} if it is approved */
    public ReceivedInvoiceView respond(long companyId, UUID id, String rejection, String authorization) {
        var actor = currentUser.resolve(authorization);
        permissions.requirePermission(companyId, PurchasingPermission.PURCHASES_CREATE.name(), authorization);
        return service.respond(companyId, id, rejection, actor.userId(),
            actor.displayName() == null ? PayableFacade.UNKNOWN_AUTHOR : actor.displayName());
    }

    /**
     * Makes a made-up invoice arrive. Only with the simulated provider.
     *
     * @param supplierId who issues it; {@code null} for an issuer that is not registered
     */
    public ReceivedInvoiceView simulate(long companyId, UUID supplierId, SimulatedInvoiceKind kind,
            String authorization) {
        permissions.requirePermission(companyId, PurchasingPermission.PURCHASES_CREATE.name(), authorization);
        if (!reception.simulated()) throw new ServiceException(ErrorCode.NOT_FOUND, NOT_SIMULATED);
        if (supplierId == null) {
            return service.receive(companyId, SimulatedReceivedInvoiceProvider.fromUnknownIssuer(kind, calendar.today()));
        }
        var issuer = service.issuer(companyId, supplierId);
        return service.receive(companyId,
            SimulatedReceivedInvoiceProvider.invoice(kind, issuer.getTaxId(), issuer.getName(), calendar.today()));
    }

    public ElectronicReception reception() {
        return reception;
    }
}
