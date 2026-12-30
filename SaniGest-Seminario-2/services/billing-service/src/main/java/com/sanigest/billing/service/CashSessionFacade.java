package com.sanigest.billing.service;

import com.sanigest.billing.client.CompanyPermissionClient;
import com.sanigest.billing.client.InvoiceSenderClient;
import com.sanigest.billing.client.CurrentUserResolver;
import com.sanigest.billing.config.BusinessCalendar;
import com.sanigest.billing.dtos.CashSessionDetail;
import com.sanigest.billing.dtos.CashSessionQuery;
import com.sanigest.billing.dtos.CloseSessionCommand;
import com.sanigest.billing.dtos.CollectionResult;
import com.sanigest.billing.dtos.ExtendSessionCommand;
import com.sanigest.billing.dtos.CurrentUserIdentity;
import com.sanigest.billing.dtos.OpenSessionCommand;
import com.sanigest.billing.dtos.PageResult;
import com.sanigest.billing.dtos.RegisterCollectionCommand;
import com.sanigest.billing.entity.CashSession;
import com.sanigest.billing.enums.BillingPermission;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

import org.springframework.stereotype.Component;

/**
 * Orchestrates the cash register: actor identity (User Service) and authorization (Company Service) <b>outside</b> the transaction;
 * then it delegates to {@link CashSessionService}.
 * <p>
 * <b>Permissions</b>: current shift, opening, closing and collecting require {@code PAYMENTS_CREATE} (OWNER, ADMIN and CASHIER), and
 * only on one's own shift, except closing an expired one, which can also be done by whoever also has
 * {@code CASH_SESSIONS_READ} (OWNER and ADMIN). History and record: {@code PAYMENTS_CREATE} (only one's own) or
 * {@code CASH_SESSIONS_READ} (everyone's: OWNER, ADMIN and ACCOUNTANT). The remote authorization is not atomic with the write (same as
 * in invoices and collections).
 */
@Component
public class CashSessionFacade {

    static final String DUPLICATE_SUBMISSION = "La operación ya se está registrando; recarga la caja";
    private static final String OPERATE = BillingPermission.PAYMENTS_CREATE.name();
    private static final String READ_ALL = BillingPermission.CASH_SESSIONS_READ.name();

    private final CurrentUserResolver currentUser;
    private final CompanyPermissionClient permissions;
    private final CashSessionService service;
    private final BusinessCalendar calendar;
    private final InvoiceSenderClient companies;

    public CashSessionFacade(CurrentUserResolver currentUser, CompanyPermissionClient permissions,
            CashSessionService service, BusinessCalendar calendar, InvoiceSenderClient companies) {
        this.currentUser = currentUser;
        this.permissions = permissions;
        this.service = service;
        this.calendar = calendar;
        this.companies = companies;
    }

    public CashSession current(long companyId, String authorization) {
        var actor = operator(companyId, authorization);
        return service.current(companyId, actor.userId());
    }

    public CashSessionDetail get(long companyId, UUID sessionId, String authorization) {
        var actor = currentUser.resolve(authorization);
        return service.get(companyId, sessionId, scope(companyId, actor, authorization));
    }

    public <T> PageResult<T> list(CashSessionQuery query, String authorization, Function<CashSession, T> mapper) {
        var actor = currentUser.resolve(authorization);
        UUID onlyCashier = scope(query.companyId(), actor, authorization);
        return service.list(onlyCashier == null ? query : query.onlyCashier(onlyCashier), mapper);
    }

    /** An already used key returns the shift opened with it; if two openings compete, the second one gets the first one's. */
    public CashSession open(OpenSessionCommand command, String authorization) {
        var actor = operator(command.companyId(), authorization);
        var existing = service.findOpenedWith(command.companyId(), command.idempotencyKey());
        if (existing.isPresent()) return existing.get();
        try {
            return service.open(command, actor.userId(), name(actor));
        } catch (DuplicateIdempotencyKeyException e) {
            return service.findOpenedWith(command.companyId(), command.idempotencyKey())
                .orElseThrow(() -> new ServiceException(ErrorCode.ALREADY_EXISTS, CashSessionService.ALREADY_OPEN));
        }
    }

    public CashSession extend(ExtendSessionCommand command, String authorization) {
        return service.extend(command, operator(command.companyId(), authorization).userId());
    }

    /** Whoever also sees everyone's shifts (OWNER and ADMIN) can close another cashier's expired one. */
    public CashSession close(CloseSessionCommand command, String authorization) {
        var actor = currentUser.resolve(authorization);
        var granted = permissions.grantedPermissions(command.companyId(), Set.of(OPERATE, READ_ALL), authorization);
        CompanyPermissionClient.require(granted, OPERATE);
        var existing = service.findClosedWith(command.companyId(), command.idempotencyKey());
        if (existing.isPresent()) return existing.get();
        try {
            return service.close(command, actor.userId(), name(actor), granted.contains(READ_ALL));
        } catch (DuplicateIdempotencyKeyException e) {
            return service.findClosedWith(command.companyId(), command.idempotencyKey())
                .orElseThrow(() -> new ServiceException(ErrorCode.ALREADY_EXISTS, DUPLICATE_SUBMISSION));
        }
    }

    /** An already used key returns the collection recorded with it, without validating again. */
    public CollectionResult collect(RegisterCollectionCommand command, String authorization) {
        var actor = operator(command.companyId(), authorization);
        var existing = service.findCollectionWith(command.companyId(), command.idempotencyKey());
        if (existing.isPresent()) return existing.get();
        try {
            return service.collect(command, actor.userId(), name(actor), calendar.today(),
                companies.receiptPrefix(command.companyId(), authorization));
        } catch (DuplicateIdempotencyKeyException e) {
            return service.findCollectionWith(command.companyId(), command.idempotencyKey())
                .orElseThrow(() -> new ServiceException(ErrorCode.ALREADY_EXISTS, DUPLICATE_SUBMISSION));
        }
    }

    private CurrentUserIdentity operator(long companyId, String authorization) {
        var actor = currentUser.resolve(authorization);
        permissions.requirePermission(companyId, OPERATE, authorization);
        return actor;
    }

    /** {@code null} if they see everyone's shifts; their own id if they only see theirs. Without either of the two, 403. */
    private UUID scope(long companyId, CurrentUserIdentity actor, String authorization) {
        var granted = permissions.grantedPermissions(companyId, Set.of(OPERATE, READ_ALL), authorization);
        if (granted.contains(READ_ALL)) return null;
        CompanyPermissionClient.require(granted, OPERATE);
        return actor.userId();
    }

    private static String name(CurrentUserIdentity actor) {
        return actor.displayName() == null ? ReceivableFacade.UNKNOWN_AUTHOR : actor.displayName();
    }
}
