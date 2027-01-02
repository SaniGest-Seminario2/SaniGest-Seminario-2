package com.sanigest.billing.utils.facade;

import com.sanigest.authorization.client.CompanyPermissionClient;
import com.sanigest.authorization.client.CurrentUserResolver;
import com.sanigest.billing.client.CustomerLookupClient;
import com.sanigest.billing.dtos.command.OpeningReceivable;
import com.sanigest.billing.dtos.integration.InvoiceCustomer;
import com.sanigest.billing.dtos.result.ImportResult;
import com.sanigest.billing.enums.permission.BillingPermission;
import com.sanigest.billing.exceptions.OpeningReceivableErrors;
import com.sanigest.billing.policy.OpeningReceivablePolicy;
import com.sanigest.billing.service.OpeningReceivableService;
import com.sanigest.billing.utils.time.BusinessCalendar;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.errors.utils.ImportRows;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

import org.springframework.stereotype.Component;

/**
 * Customers' opening balances: it authorizes ({@code RECEIVABLES_MANAGE}: OWNER, ADMIN and ACCOUNTANT) and finds the
 * customers in Customer Service <b>outside</b> the transaction; then it delegates to {@link OpeningReceivableService}.
 */
@Component
public class OpeningReceivableFacade {

    private static final String MANAGE = BillingPermission.RECEIVABLES_MANAGE.name();

    private final CurrentUserResolver currentUser;
    private final CompanyPermissionClient permissions;
    private final CustomerLookupClient customers;
    private final OpeningReceivableService service;
    private final BusinessCalendar calendar;

    public OpeningReceivableFacade(CurrentUserResolver currentUser, CompanyPermissionClient permissions,
            CustomerLookupClient customers, OpeningReceivableService service, BusinessCalendar calendar) {
        this.currentUser = currentUser;
        this.permissions = permissions;
        this.customers = customers;
        this.service = service;
        this.calendar = calendar;
    }

    /** An inactive customer can also owe money: they only have to exist. */
    public ImportResult importAll(long companyId, List<OpeningReceivable> rows, boolean validateOnly, String authorization) {
        var today = calendar.today();
        var valid = ImportRows.map(rows, row -> OpeningReceivablePolicy.apply(row, today));
        var actor = currentUser.resolve(authorization);
        permissions.requirePermission(companyId, MANAGE, authorization);
        var found = customers.findAll(companyId,
            valid.stream().map(OpeningReceivable::customerTaxId).filter(Objects::nonNull).distinct().toList(),
            valid.stream().filter(openingReceivable -> openingReceivable.customerTaxId() == null)
            .map(OpeningReceivable::customerName).distinct().toList(),
            authorization);
        var customerOf = ImportRows.map(valid, row -> customerOf(row, found));
        return service.importAll(companyId, valid, customerOf, actor.userId(), validateOnly);
    }

    public void delete(long companyId, UUID invoiceId, String authorization) {
        var actor = currentUser.resolve(authorization);
        permissions.requirePermission(companyId, MANAGE, authorization);
        service.delete(companyId, invoiceId, actor.userId());
    }

    private static InvoiceCustomer customerOf(OpeningReceivable row, List<InvoiceCustomer> found) {
        if (row.customerTaxId() != null) {
            return found.stream().filter(invoiceCustomer -> row.customerTaxId().equals(invoiceCustomer.taxId()))
                .findFirst()
                .orElseThrow(() -> invalidArgument("customerTaxId", OpeningReceivableErrors.UNKNOWN_TAX_ID));
        }
        var named = found.stream().filter(invoiceCustomer -> invoiceCustomer.name()
            .equalsIgnoreCase(row.customerName())).toList();
        if (named.isEmpty()) throw invalidArgument("customerName", OpeningReceivableErrors.UNKNOWN_NAME);
        if (named.size() > 1) throw invalidArgument("customerName", OpeningReceivableErrors.AMBIGUOUS_NAME);
        return named.getFirst();
    }

    private static ServiceException invalidArgument(String field, String message) {
        return new ServiceException(ErrorCode.INVALID_ARGUMENT, field + ": " + message);
    }
}
