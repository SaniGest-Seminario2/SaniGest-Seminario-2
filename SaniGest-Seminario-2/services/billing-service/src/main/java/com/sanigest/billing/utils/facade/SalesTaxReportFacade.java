package com.sanigest.billing.utils.facade;

import com.sanigest.authorization.client.CompanyPermissionClient;
import com.sanigest.authorization.client.CurrentUserResolver;
import com.sanigest.billing.client.InvoiceSenderClient;
import com.sanigest.billing.dtos.report.Report607;
import com.sanigest.billing.dtos.report.Report608;
import com.sanigest.billing.dtos.report.SalesIt1;
import com.sanigest.billing.entity.It1Draft;
import com.sanigest.billing.entity.embeddable.It1Entries;
import com.sanigest.billing.enums.permission.BillingPermission;
import com.sanigest.billing.exceptions.SalesTaxReportErrors;
import com.sanigest.billing.policy.Report607Policy;
import com.sanigest.billing.service.SalesIt1Service;
import com.sanigest.billing.service.SalesTaxReportService;
import com.sanigest.billing.utils.export.TaxReportFile;
import com.sanigest.billing.utils.time.BusinessCalendar;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import java.time.YearMonth;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.stereotype.Component;

/** Authorizes the 607, the 608 and the IT-1, and makes the calls to other services <b>outside</b> the transaction. */
@Component
public class SalesTaxReportFacade {

    private static final Set<String> READ =
        permissionNames(BillingPermission.DGII_MODULES, BillingPermission.REPORTS_READ,
        BillingPermission.INVOICES_READ, BillingPermission.PAYMENTS_READ);
    private static final Set<String> EXPORT =
        permissionNames(BillingPermission.DGII_MODULES, BillingPermission.REPORTS_READ,
        BillingPermission.INVOICES_READ, BillingPermission.PAYMENTS_READ, BillingPermission.REPORTS_EXPORT);

    private final CompanyPermissionClient permissions;
    private final InvoiceSenderClient companies;
    private final SalesTaxReportService service;
    private final SalesIt1Service it1;
    private final CurrentUserResolver currentUser;
    private final BusinessCalendar calendar;

    public SalesTaxReportFacade(CompanyPermissionClient permissions, InvoiceSenderClient companies,
            SalesTaxReportService service, SalesIt1Service it1, CurrentUserResolver currentUser, BusinessCalendar calendar) {
        this.permissions = permissions;
        this.companies = companies;
        this.service = service;
        this.it1 = it1;
        this.currentUser = currentUser;
        this.calendar = calendar;
    }

    public Report607 getSalesReport(long companyId, YearMonth month, String authorization) {
        return service.buildSalesReport(companyId, month, authorize(companyId, month, READ, authorization));
    }

    public TaxReportFile exportSales(long companyId, YearMonth month, String authorization) {
        var report = service.buildSalesReport(companyId, month, authorize(companyId, month, EXPORT, authorization));
        requireRecords(report.taxId(), report.valid().size(), TaxReportFile.MAX_607);
        return TaxReportFile.of(report);
    }

    public Report608 getVoidedReport(long companyId, YearMonth month, String authorization) {
        return service.buildVoidedReport(companyId, month, authorize(companyId, month, READ, authorization));
    }

    public TaxReportFile exportVoided(long companyId, YearMonth month, String authorization) {
        var report = service.buildVoidedReport(companyId, month, authorize(companyId, month, EXPORT, authorization));
        // Before writing it: a voided range may have millions of numbers.
        requireRecords(report.taxId(), report.records(), TaxReportFile.MAX_608);
        return TaxReportFile.of(report);
    }

    public SalesIt1 getSalesIt1(long companyId, YearMonth month, String authorization) {
        require(companyId, month, READ, authorization);
        return it1.getSales(companyId, month);
    }

    public It1Draft saveIt1(long companyId, YearMonth month, It1Entries entries, String authorization) {
        require(companyId, month, EXPORT, authorization);
        return it1.save(companyId, month, entries, currentUser.resolve(authorization).userId());
    }

    /** @return the company's RNC; {@code null} if it has none */
    private String authorize(long companyId, YearMonth month, Set<String> required, String authorization) {
        require(companyId, month, required, authorization);
        return Report607Policy.taxId(companies.get(companyId, authorization).taxId());
    }

    private void require(long companyId, YearMonth month, Set<String> required, String authorization) {
        var granted = permissions.grantedPermissions(companyId, required, authorization);
        required.forEach(permission -> CompanyPermissionClient.require(granted, permission));
        if (month.isAfter(YearMonth.from(calendar.today()))) throw invalidArgument(SalesTaxReportErrors.FUTURE_MONTH);
    }

    private static void requireRecords(String taxId, long records, int max) {
        if (taxId == null) throw invalidArgument(SalesTaxReportErrors.WITHOUT_TAX_ID);
        if (records == 0) throw invalidArgument(SalesTaxReportErrors.WITHOUT_ROWS);
        if (records > max) throw invalidArgument(SalesTaxReportErrors.TOO_MANY_ROWS.formatted(max));
    }

    private static ServiceException invalidArgument(String message) {
        return new ServiceException(ErrorCode.INVALID_ARGUMENT, message);
    }

    private static Set<String> permissionNames(BillingPermission... permissions) {
        return Stream.of(permissions).map(Enum::name).collect(Collectors.toUnmodifiableSet());
    }
}
