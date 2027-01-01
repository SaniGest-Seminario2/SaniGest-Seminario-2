package com.sanigest.purchasing.utils.facade;

import com.sanigest.authorization.client.CompanyPermissionClient;
import com.sanigest.authorization.client.CurrentUserResolver;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.errors.utils.ImportRows;
import com.sanigest.purchasing.dtos.command.OpeningPayable;
import com.sanigest.purchasing.dtos.result.ImportResult;
import com.sanigest.purchasing.enums.permission.PurchasingPermission;
import com.sanigest.purchasing.enums.type.PurchaseType;
import com.sanigest.purchasing.exceptions.OpeningPayableErrors;
import com.sanigest.purchasing.exceptions.PayableErrors;
import com.sanigest.purchasing.policy.OpeningPayablePolicy;
import com.sanigest.purchasing.service.OpeningPayableService;
import com.sanigest.purchasing.utils.time.BusinessCalendar;

import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Component;

/**
 * The suppliers' opening balances: it authorizes <b>outside</b> the transaction and delegates to
 * {@link OpeningPayableService}.
 * It requires {@code PAYABLES_MANAGE} (OWNER, ADMIN and ACCOUNTANT) and the read permission of each type, like recording
 * a payment.
 */
@Component
public class OpeningPayableFacade {

    private static final String MANAGE = PurchasingPermission.PAYABLES_MANAGE.name();

    private final CurrentUserResolver currentUser;
    private final CompanyPermissionClient permissions;
    private final OpeningPayableService service;
    private final BusinessCalendar calendar;

    public OpeningPayableFacade(CurrentUserResolver currentUser, CompanyPermissionClient permissions,
            OpeningPayableService service, BusinessCalendar calendar) {
        this.currentUser = currentUser;
        this.permissions = permissions;
        this.service = service;
        this.calendar = calendar;
    }

    public ImportResult importAll(long companyId, List<OpeningPayable> rows, boolean validateOnly, String authorization) {
        var today = calendar.today();
        var valid = ImportRows.map(rows, row -> OpeningPayablePolicy.apply(row, today));
        var actor = currentUser.resolve(authorization);
        var readable = readableTypes(companyId, authorization);
        ImportRows.map(valid, row -> {
            if (!readable.contains(row.type())) throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "type: " + OpeningPayableErrors.TYPE_DENIED);
            return row;
        });
        return service.importAll(companyId, valid, actor.userId(), validateOnly);
    }

    public void delete(long companyId, UUID purchaseId, String authorization) {
        var actor = currentUser.resolve(authorization);
        service.delete(companyId, purchaseId, readableTypes(companyId, authorization), actor.userId());
    }

    /** It requires {@code PAYABLES_MANAGE} in the same query. */
    private Set<PurchaseType> readableTypes(long companyId, String authorization) {
        var asked = new HashSet<>(Set.of(MANAGE));
        for (var type : PurchaseType.values()) asked.add(type.readPermission().name());
        var granted = permissions.grantedPermissions(companyId, asked, authorization);
        if (!granted.contains(MANAGE)) throw PayableErrors.denied();
        var readable = EnumSet.noneOf(PurchaseType.class);
        for (var type : PurchaseType.values()) if (granted.contains(type.readPermission().name())) readable.add(type);
        return readable;
    }
}
