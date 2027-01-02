package com.sanigest.purchasing.utils.facade;

import com.sanigest.authorization.client.CompanyPermissionClient;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.purchasing.client.CompanyTaxIdClient;
import com.sanigest.purchasing.dtos.report.PurchasesIt1;
import com.sanigest.purchasing.dtos.report.Report606;
import com.sanigest.purchasing.enums.permission.PurchasingPermission;
import com.sanigest.purchasing.exceptions.PayableErrors;
import com.sanigest.purchasing.exceptions.Report606Errors;
import com.sanigest.purchasing.service.Report606Service;
import com.sanigest.purchasing.utils.export.Report606File;
import com.sanigest.purchasing.utils.time.BusinessCalendar;

import java.time.YearMonth;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.stereotype.Component;

/**
 * Authorizes the 606 and the IT-1's purchases, and requests the company's RNC <b>outside</b> the transaction. It requires reading purchases and
 * expenses: a 606 with only a part would be false.
 */
@Component
public class Report606Facade {

    private static final Set<String> READ =
        permissionNames(PurchasingPermission.DGII_MODULES, PurchasingPermission.REPORTS_READ,
        PurchasingPermission.PURCHASES_READ, PurchasingPermission.EXPENSES_READ);
    private static final Set<String> EXPORT =
        permissionNames(PurchasingPermission.DGII_MODULES, PurchasingPermission.REPORTS_READ,
        PurchasingPermission.PURCHASES_READ, PurchasingPermission.EXPENSES_READ, PurchasingPermission.REPORTS_EXPORT);

    private final CompanyPermissionClient permissions;
    private final CompanyTaxIdClient companies;
    private final Report606Service service;
    private final BusinessCalendar calendar;

    public Report606Facade(CompanyPermissionClient permissions, CompanyTaxIdClient companies, Report606Service service,
            BusinessCalendar calendar) {
        this.permissions = permissions;
        this.companies = companies;
        this.service = service;
        this.calendar = calendar;
    }

    public Report606 get(long companyId, YearMonth month, String authorization) {
        return getReport(companyId, month, READ, authorization);
    }

    /** The same report, checked that it can be written ({@link Report606File}). */
    public Report606 export(long companyId, YearMonth month, String authorization) {
        var report = getReport(companyId, month, EXPORT, authorization);
        if (report.taxId() == null) throw invalidArgument(Report606Errors.WITHOUT_TAX_ID);
        int rows = report.valid().size();
        if (rows == 0) throw invalidArgument(Report606Errors.WITHOUT_ROWS);
        if (rows > Report606File.MAX_ROWS) throw invalidArgument(Report606Errors.TOO_MANY_ROWS);
        return report;
    }

    public PurchasesIt1 getPurchasesIt1(long companyId, YearMonth month, String authorization) {
        return service.buildPurchasesIt1(companyId, month, authorize(companyId, month, READ, authorization));
    }

    private Report606 getReport(long companyId, YearMonth month, Set<String> required, String authorization) {
        return service.buildReport(companyId, month, authorize(companyId, month, required, authorization));
    }

    /** @return the company's RNC */
    private String authorize(long companyId, YearMonth month, Set<String> required, String authorization) {
        if (!permissions.grantedPermissions(companyId, required, authorization).containsAll(required)) {
            throw PayableErrors.denied();
        }
        if (month.isAfter(YearMonth.from(calendar.today()))) throw invalidArgument(Report606Errors.FUTURE_MONTH);
        return companies.taxId(companyId, authorization);
    }

    private static ServiceException invalidArgument(String message) {
        return new ServiceException(ErrorCode.INVALID_ARGUMENT, message);
    }

    private static Set<String> permissionNames(PurchasingPermission... permissions) {
        return Stream.of(permissions).map(Enum::name).collect(Collectors.toUnmodifiableSet());
    }
}
