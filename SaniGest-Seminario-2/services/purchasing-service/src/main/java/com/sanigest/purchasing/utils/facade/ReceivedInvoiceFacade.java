package com.sanigest.purchasing.utils.facade;

import com.sanigest.authorization.client.CompanyPermissionClient;
import com.sanigest.authorization.client.CurrentUserResolver;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.paging.PageResult;
import com.sanigest.purchasing.client.provider.ElectronicReception;
import com.sanigest.purchasing.client.provider.SimulatedReceivedInvoiceProvider;
import com.sanigest.purchasing.dtos.query.ReceivedInvoiceQuery;
import com.sanigest.purchasing.dtos.view.ReceivedInvoiceView;
import com.sanigest.purchasing.enums.permission.PurchasingPermission;
import com.sanigest.purchasing.enums.type.SimulatedInvoiceKind;
import com.sanigest.purchasing.exceptions.PayableErrors;
import com.sanigest.purchasing.exceptions.ReceivedInvoiceErrors;
import com.sanigest.purchasing.service.ReceivedInvoiceService;
import com.sanigest.purchasing.utils.time.BusinessCalendar;

import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

import org.springframework.stereotype.Component;

/**
 * Identity and authorization, outside the transaction. Viewing requires {@code PURCHASES_READ}; responding and
 * simulating, {@code PURCHASES_CREATE}; all of it, also {@code DGII_MODULES}. Registering the purchase is a normal creation ({@link PurchaseFacade}), with
 * its type's permission.
 */
@Component
public class ReceivedInvoiceFacade {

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
        require(query.companyId(), PurchasingPermission.PURCHASES_READ, authorization);
        return service.list(query, mapper);
    }

    public ReceivedInvoiceView get(long companyId, UUID id, String authorization) {
        require(companyId, PurchasingPermission.PURCHASES_READ, authorization);
        return service.get(companyId, id);
    }

    /** @param rejection reason for the rejection; {@code null} if it is approved */
    public ReceivedInvoiceView respond(long companyId, UUID id, String rejection, String authorization) {
        var actor = currentUser.resolve(authorization);
        require(companyId, PurchasingPermission.PURCHASES_CREATE, authorization);
        return service.respond(companyId, id, rejection, actor.userId(),
            actor.displayName());
    }

    /**
     * Makes a made-up invoice arrive. Only with the simulated provider.
     *
     * @param supplierId who issues it; {@code null} for an issuer that is not registered
     */
    public ReceivedInvoiceView simulate(long companyId, UUID supplierId, SimulatedInvoiceKind kind,
            String authorization) {
        require(companyId, PurchasingPermission.PURCHASES_CREATE, authorization);
        if (!reception.simulated()) throw new ServiceException(ErrorCode.NOT_FOUND, ReceivedInvoiceErrors.NOT_SIMULATED);
        if (supplierId == null) {
            return service.receive(companyId, SimulatedReceivedInvoiceProvider.fromUnknownIssuer(kind, calendar.today()));
        }
        var issuer = service.requireIssuer(companyId, supplierId);
        return service.receive(companyId,
            SimulatedReceivedInvoiceProvider.buildInvoice(kind, issuer.getTaxId(), issuer.getName(), calendar.today()));
    }

    private void require(long companyId, PurchasingPermission permission, String authorization) {
        var required = Set.of(PurchasingPermission.DGII_MODULES.name(), permission.name());
        if (!permissions.grantedPermissions(companyId, required, authorization).containsAll(required)) {
            throw PayableErrors.denied();
        }
    }

    public ElectronicReception getReceptionMode() {
        return reception;
    }
}
