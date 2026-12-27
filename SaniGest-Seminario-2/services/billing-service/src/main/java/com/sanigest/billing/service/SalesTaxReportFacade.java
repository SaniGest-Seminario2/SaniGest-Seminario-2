package com.sanigest.billing.service;

import com.sanigest.billing.client.CompanyPermissionClient;
import com.sanigest.billing.client.CurrentUserResolver;
import com.sanigest.billing.client.InvoiceSenderClient;
import com.sanigest.billing.config.BusinessCalendar;
import com.sanigest.billing.dtos.Report607;
import com.sanigest.billing.dtos.Report608;
import com.sanigest.billing.dtos.SalesIt1;
import com.sanigest.billing.entity.It1Draft;
import com.sanigest.billing.entity.It1Entries;
import com.sanigest.billing.enums.BillingPermission;
import com.sanigest.billing.policy.Report607Policy;
import com.sanigest.billing.policy.TaxReportFile;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.time.YearMonth;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.stereotype.Component;

/** Autoriza el 607, el 608 y el IT-1, y hace las llamadas a otros servicios <b>fuera</b> de la transacción. */
@Component
public class SalesTaxReportFacade {

    static final String FUTURE_MONTH = "month: No puede ser un mes futuro";
    static final String WITHOUT_TAX_ID = "month: La empresa no tiene un RNC o cédula válido en su configuración";
    static final String WITHOUT_ROWS = "month: No hay registros que enviar en el archivo";
    static final String TOO_MANY_ROWS = "month: La DGII admite hasta %d registros por envío";
    private static final Set<String> READ = names(BillingPermission.REPORTS_READ, BillingPermission.INVOICES_READ,
        BillingPermission.PAYMENTS_READ);
    private static final Set<String> EXPORT = names(BillingPermission.REPORTS_READ, BillingPermission.INVOICES_READ,
        BillingPermission.PAYMENTS_READ, BillingPermission.REPORTS_EXPORT);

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

    public Report607 sales(long companyId, YearMonth month, String authorization) {
        return service.sales(companyId, month, authorize(companyId, month, READ, authorization));
    }

    public TaxReportFile exportSales(long companyId, YearMonth month, String authorization) {
        var report = service.sales(companyId, month, authorize(companyId, month, EXPORT, authorization));
        requireRecords(report.taxId(), report.valid().size(), TaxReportFile.MAX_607);
        return TaxReportFile.of(report);
    }

    public Report608 voided(long companyId, YearMonth month, String authorization) {
        return service.voided(companyId, month, authorize(companyId, month, READ, authorization));
    }

    public TaxReportFile exportVoided(long companyId, YearMonth month, String authorization) {
        var report = service.voided(companyId, month, authorize(companyId, month, EXPORT, authorization));
        // Antes de escribirlo: un rango anulado puede tener millones de números.
        requireRecords(report.taxId(), report.records(), TaxReportFile.MAX_608);
        return TaxReportFile.of(report);
    }

    public SalesIt1 it1(long companyId, YearMonth month, String authorization) {
        require(companyId, month, READ, authorization);
        return it1.sales(companyId, month);
    }

    public It1Draft saveIt1(long companyId, YearMonth month, It1Entries entries, String authorization) {
        require(companyId, month, EXPORT, authorization);
        return it1.save(companyId, month, entries, currentUser.resolve(authorization).userId());
    }

    /** @return el RNC de la empresa; {@code null} si no tiene */
    private String authorize(long companyId, YearMonth month, Set<String> required, String authorization) {
        require(companyId, month, required, authorization);
        return Report607Policy.taxId(companies.get(companyId, authorization).taxId());
    }

    private void require(long companyId, YearMonth month, Set<String> required, String authorization) {
        var granted = permissions.grantedPermissions(companyId, required, authorization);
        required.forEach(permission -> CompanyPermissionClient.require(granted, permission));
        if (month.isAfter(YearMonth.from(calendar.today()))) throw invalid(FUTURE_MONTH);
    }

    private static void requireRecords(String taxId, long records, int max) {
        if (taxId == null) throw invalid(WITHOUT_TAX_ID);
        if (records == 0) throw invalid(WITHOUT_ROWS);
        if (records > max) throw invalid(TOO_MANY_ROWS.formatted(max));
    }

    private static ServiceException invalid(String message) {
        return new ServiceException(ErrorCode.INVALID_ARGUMENT, message);
    }

    private static Set<String> names(BillingPermission... permissions) {
        return Stream.of(permissions).map(Enum::name).collect(Collectors.toUnmodifiableSet());
    }
}
