package com.sanigest.billing.utils.facade;

import com.sanigest.authorization.client.CompanyPermissionClient;
import com.sanigest.authorization.client.CurrentUserResolver;
import com.sanigest.billing.client.InvoiceSenderClient;
import com.sanigest.billing.dtos.command.RegisterPaymentCommand;
import com.sanigest.billing.dtos.page.CustomerAgingPage;
import com.sanigest.billing.dtos.page.ReceivablePage;
import com.sanigest.billing.dtos.query.CustomerPaymentsQuery;
import com.sanigest.billing.dtos.query.ReceivableQuery;
import com.sanigest.billing.dtos.result.PaymentResult;
import com.sanigest.billing.dtos.summary.CustomerBalance;
import com.sanigest.billing.dtos.view.CustomerPayment;
import com.sanigest.billing.dtos.view.ReceivableDetail;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.enums.permission.BillingPermission;
import com.sanigest.billing.exceptions.DuplicateIdempotencyKeyException;
import com.sanigest.billing.exceptions.ReceivableErrors;
import com.sanigest.billing.service.ReceivableService;
import com.sanigest.billing.utils.time.BusinessCalendar;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.paging.PageResult;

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
 * {@code PAYMENTS_READ} (without it the record comes without collections, it is not rejected); a customer's collections,
 * both; recording a collection
 * {@code PAYMENTS_CREATE} (OWNER, ADMIN and CASHIER). The remote authorization is not atomic with the write (same as
 * in invoices).
 */
@Component
public class ReceivableFacade {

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
    public List<CustomerBalance> listCustomerBalances(long companyId, List<UUID> customerIds, String authorization) {
        permissions.requirePermission(companyId, READ, authorization);
        return service.listCustomerBalances(companyId, customerIds);
    }

    /** A customer's collections: it is only the history, so without {@code PAYMENTS_READ} it is rejected. */
    public PageResult<CustomerPayment> listCustomerPayments(CustomerPaymentsQuery query, String authorization) {
        var granted = permissions.grantedPermissions(query.companyId(), Set.of(READ, PAYMENTS_READ), authorization);
        CompanyPermissionClient.require(granted, READ);
        CompanyPermissionClient.require(granted, PAYMENTS_READ);
        return service.listCustomerPayments(query);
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
        String author = actor.displayName();
        try {
            return service.register(command, actor.userId(), author, calendar.today(),
                companies.receiptPrefix(command.companyId(), authorization));
        } catch (DuplicateIdempotencyKeyException exception) {
            return service.findByIdempotencyKey(command.companyId(), command.idempotencyKey())
                .orElseThrow(() -> new ServiceException(ErrorCode.ALREADY_EXISTS, ReceivableErrors.DUPLICATE_SUBMISSION));
        }
    }
}
