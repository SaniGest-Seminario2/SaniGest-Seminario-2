package com.sanigest.billing.service;

import com.sanigest.billing.client.CompanyPermissionClient;
import com.sanigest.billing.client.InvoiceSenderClient;
import com.sanigest.billing.client.CurrentUserResolver;
import com.sanigest.billing.config.BusinessCalendar;
import com.sanigest.billing.dtos.CustomerAgingPage;
import com.sanigest.billing.dtos.CustomerBalance;
import com.sanigest.billing.dtos.PaymentResult;
import com.sanigest.billing.dtos.ReceivableDetail;
import com.sanigest.billing.dtos.ReceivablePage;
import com.sanigest.billing.dtos.ReceivableQuery;
import com.sanigest.billing.dtos.RegisterPaymentCommand;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.enums.BillingPermission;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

import org.springframework.stereotype.Component;

/**
 * Orchestrates accounts receivable: actor identity (User Service) and authorization (Company Service) <b>outside</b>
 * the transaction; then it delegates to {@link ReceivableService}.
 * <p>
 * <b>Permissions</b>: list and record {@code RECEIVABLES_READ}; the record's collection history, also
 * {@code PAYMENTS_READ} (without it the record comes without collections, it is not rejected); recording a collection
 * {@code PAYMENTS_CREATE} (OWNER, ADMIN and CASHIER). The remote authorization is not atomic with the write (same as
 * in invoices).
 */
@Component
public class ReceivableFacade {

    static final String DUPLICATE_SUBMISSION = "El cobro ya se está registrando; recarga la cuenta";
    static final String UNKNOWN_AUTHOR = "Usuario";
    private static final String READ = BillingPermission.RECEIVABLES_READ.name();
    private static final String PAYMENTS_READ = BillingPermission.PAYMENTS_READ.name();
    private static final String PAYMENTS_CREATE = BillingPermission.PAYMENTS_CREATE.name();

    private final CurrentUserResolver currentUser;
    private final CompanyPermissionClient permissions;
    private final ReceivableService service;
    private final BusinessCalendar calendar;
    private final InvoiceSenderClient companies;

    public ReceivableFacade(CurrentUserResolver currentUser, CompanyPermissionClient permissions,
            ReceivableService service, BusinessCalendar calendar, InvoiceSenderClient companies) {
        this.currentUser = currentUser;
        this.permissions = permissions;
        this.service = service;
        this.calendar = calendar;
        this.companies = companies;
    }

    public <T> ReceivablePage<T> list(ReceivableQuery query, String authorization, Function<Invoice, T> mapper) {
        permissions.requirePermission(query.companyId(), READ, authorization);
        return service.list(query, mapper);
    }

    /** Aging of balances per customer. */
    public CustomerAgingPage byCustomer(ReceivableQuery query, String authorization) {
        permissions.requirePermission(query.companyId(), READ, authorization);
        return service.byCustomer(query);
    }

    /** Outstanding balance of several customers (column of the customer list). */
    public List<CustomerBalance> balances(long companyId, List<UUID> customerIds, String authorization) {
        permissions.requirePermission(companyId, READ, authorization);
        return service.balances(companyId, customerIds);
    }

    /** A single call to Company Service decides the record and the history. */
    public ReceivableDetail get(long companyId, UUID invoiceId, String authorization) {
        var granted = permissions.grantedPermissions(companyId, Set.of(READ, PAYMENTS_READ), authorization);
        CompanyPermissionClient.require(granted, READ);
        return service.get(companyId, invoiceId, granted.contains(PAYMENTS_READ), calendar.today());
    }

    /**
     * Records a collection. An already used key returns the existing collection (and the invoice's current status)
     * without validating again. If two submissions with the same key compete, the second one returns the first one's.
     */
    public PaymentResult register(RegisterPaymentCommand command, String authorization) {
        var actor = currentUser.resolve(authorization);
        var closedMonths = permissions.requirePermission(command.companyId(), PAYMENTS_CREATE, authorization);
        var existing = service.findByIdempotencyKey(command.companyId(), command.idempotencyKey());
        if (existing.isPresent()) {
            return existing.get();
        }
        closedMonths.requireOpen("paymentDate", command.paymentDate());
        String author = actor.displayName() == null ? UNKNOWN_AUTHOR : actor.displayName();
        try {
            return service.register(command, actor.userId(), author, calendar.today(),
                companies.receiptPrefix(command.companyId(), authorization));
        } catch (DuplicateIdempotencyKeyException e) {
            return service.findByIdempotencyKey(command.companyId(), command.idempotencyKey())
                .orElseThrow(() -> new ServiceException(ErrorCode.ALREADY_EXISTS, DUPLICATE_SUBMISSION));
        }
    }
}
