package com.sanigest.purchasing.service;

import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.purchasing.client.CompanyPermissionClient;
import com.sanigest.purchasing.client.CompanyTaxIdClient;
import com.sanigest.purchasing.config.BusinessCalendar;
import com.sanigest.purchasing.dtos.PurchasesIt1;
import com.sanigest.purchasing.dtos.Report606;
import com.sanigest.purchasing.enums.PurchasingPermission;
import com.sanigest.purchasing.policy.Report606File;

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

    static final String FUTURE_MONTH = "month: No puede ser un mes futuro";
    static final String WITHOUT_TAX_ID = "month: La empresa no tiene un RNC o cédula válido en su configuración";
    static final String WITHOUT_ROWS = "month: No hay registros que enviar; si no hubo compras, declara el 606 en cero";
    static final String TOO_MANY_ROWS = "month: La DGII admite hasta " + Report606File.MAX_ROWS + " registros por envío";
    private static final Set<String> READ = names(PurchasingPermission.REPORTS_READ, PurchasingPermission.PURCHASES_READ,
        PurchasingPermission.EXPENSES_READ);
    private static final Set<String> EXPORT = names(PurchasingPermission.REPORTS_READ, PurchasingPermission.PURCHASES_READ,
        PurchasingPermission.EXPENSES_READ, PurchasingPermission.REPORTS_EXPORT);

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
        return report(companyId, month, READ, authorization);
    }

    /** The same report, checked that it can be written ({@link Report606File}). */
    public Report606 export(long companyId, YearMonth month, String authorization) {
        var report = report(companyId, month, EXPORT, authorization);
        if (report.taxId() == null) throw invalid(WITHOUT_TAX_ID);
        int rows = report.valid().size();
        if (rows == 0) throw invalid(WITHOUT_ROWS);
        if (rows > Report606File.MAX_ROWS) throw invalid(TOO_MANY_ROWS);
        return report;
    }

    public PurchasesIt1 it1(long companyId, YearMonth month, String authorization) {
        return service.it1(companyId, month, authorize(companyId, month, READ, authorization));
    }

    private Report606 report(long companyId, YearMonth month, Set<String> required, String authorization) {
        return service.report(companyId, month, authorize(companyId, month, required, authorization));
    }

    /** @return the company's RNC */
    private String authorize(long companyId, YearMonth month, Set<String> required, String authorization) {
        if (!permissions.grantedPermissions(companyId, required, authorization).containsAll(required)) {
            throw PayableFacade.denied();
        }
        if (month.isAfter(YearMonth.from(calendar.today()))) throw invalid(FUTURE_MONTH);
        return companies.taxId(companyId, authorization);
    }

    private static ServiceException invalid(String message) {
        return new ServiceException(ErrorCode.INVALID_ARGUMENT, message);
    }

    private static Set<String> names(PurchasingPermission... permissions) {
        return Stream.of(permissions).map(Enum::name).collect(Collectors.toUnmodifiableSet());
    }
}
