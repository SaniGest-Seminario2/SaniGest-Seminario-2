package com.sanigest.billing.utils.facade;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.sanigest.authorization.client.CompanyPermissionClient;
import com.sanigest.authorization.client.CurrentUserResolver;
import com.sanigest.authorization.dtos.CurrentUserIdentity;
import com.sanigest.billing.client.InvoiceSenderClient;
import com.sanigest.billing.dtos.integration.InvoiceSender;
import com.sanigest.billing.dtos.report.Report607;
import com.sanigest.billing.dtos.report.Report608;
import com.sanigest.billing.entity.embeddable.It1Entries;
import com.sanigest.billing.enums.type.VoidType;
import com.sanigest.billing.exceptions.SalesTaxReportErrors;
import com.sanigest.billing.service.SalesIt1Service;
import com.sanigest.billing.service.SalesTaxReportService;
import com.sanigest.billing.utils.time.BusinessCalendar;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/** Who sees and who downloads the 607 and the 608, and when there is no file. */
class SalesTaxReportFacadeTest {

    private static final String TOKEN = "Bearer t";
    private static final YearMonth MONTH = YearMonth.parse("2026-12");

    private final CompanyPermissionClient permissions = mock(CompanyPermissionClient.class);
    private final InvoiceSenderClient companies = mock(InvoiceSenderClient.class);
    private final SalesTaxReportService service = mock(SalesTaxReportService.class);
    private final SalesIt1Service it1 = mock(SalesIt1Service.class);
    private final CurrentUserResolver users = mock(CurrentUserResolver.class);
    /** December 31 at 22:00 in Santo Domingo: in UTC it is already January. */
    private final SalesTaxReportFacade facade = new SalesTaxReportFacade(permissions, companies, service, it1, users,
        new BusinessCalendar(Clock.fixed(Instant.parse("2027-01-01T02:00:00Z"), ZoneOffset.UTC)));

    @BeforeEach
    void company() {
        company("4-01-00755-1");
        grant("DGII_MODULES", "REPORTS_READ", "INVOICES_READ", "PAYMENTS_READ", "REPORTS_EXPORT");
        when(service.buildSalesReport(anyLong(), any(), any()))
            .thenAnswer(call -> new Report607(MONTH, call.getArgument(2),
            List.of(), null, null, 0, 0, null));
        voids(1, 3);
    }

    private void company(String taxId) {
        when(companies.get(10, TOKEN)).thenReturn(new InvoiceSender("Ferretería", null, false, null, taxId, false));
    }

    private void voids(long from, long to) {
        when(service.buildVoidedReport(anyLong(), any(), any()))
            .thenAnswer(call -> new Report608(MONTH, call.getArgument(2),
            List.of(new Report608.Range(UUID.randomUUID(), "B02", from, to, LocalDate.parse("2026-12-05"),
                VoidType.LOST_OR_STOLEN, "Robo"))));
    }

    private void grant(String... granted) {
        when(permissions.grantedPermissions(eq(10L), anyCollection(), eq(TOKEN))).thenReturn(Set.of(granted));
    }

    private static void rejects(String message, Executable action) {
        assertEquals(message, assertThrows(ServiceException.class, action).getMessage());
    }

    private static void denies(Executable action) {
        assertEquals(ErrorCode.PERMISSION_DENIED, assertThrows(ServiceException.class, action).getCode());
    }

    @Test
    void aPartialReportIsNeverShown() {
        grant("DGII_MODULES", "REPORTS_READ", "INVOICES_READ");
        denies(() -> facade.getSalesReport(10, MONTH, TOKEN));
        denies(() -> facade.getVoidedReport(10, MONTH, TOKEN));
        verifyNoInteractions(service, companies);
    }

    @Test
    void aCompanyOutsideTheDgiiHasNoFormats() {
        grant("REPORTS_READ", "INVOICES_READ", "PAYMENTS_READ", "REPORTS_EXPORT");
        denies(() -> facade.getSalesReport(10, MONTH, TOKEN));
        denies(() -> facade.exportVoided(10, MONTH, TOKEN));
        denies(() -> facade.getSalesIt1(10, MONTH, TOKEN));
        verifyNoInteractions(service, it1, companies);
    }

    @Test
    void theIt1IsReadLikeThe607AndSavedLikeAFile() {
        var user = UUID.randomUUID();
        when(users.resolve(TOKEN)).thenReturn(new CurrentUserIdentity(user, "Ana"));
        var entries = new It1Entries(null, null, 0, null, null, null, null, null, null, null, null, null);
        facade.saveIt1(10, MONTH, entries, TOKEN);
        verify(it1).save(10, MONTH, entries, user);
        rejects(SalesTaxReportErrors.FUTURE_MONTH, () -> facade.saveIt1(10, MONTH.plusMonths(1), entries, TOKEN));
        grant("DGII_MODULES", "REPORTS_READ", "INVOICES_READ", "PAYMENTS_READ");
        facade.getSalesIt1(10, MONTH, TOKEN);
        verify(it1).getSales(10, MONTH);
        denies(() -> facade.saveIt1(10, MONTH, entries, TOKEN));
        grant("DGII_MODULES", "REPORTS_READ", "INVOICES_READ");
        denies(() -> facade.getSalesIt1(10, MONTH, TOKEN));
    }

    @Test
    void theFilesAlsoRequireExport() {
        grant("DGII_MODULES", "REPORTS_READ", "INVOICES_READ", "PAYMENTS_READ");
        assertEquals("401007551", facade.getSalesReport(10, MONTH, TOKEN).taxId());
        assertEquals("401007551", facade.getVoidedReport(10, MONTH, TOKEN).taxId());
        denies(() -> facade.exportSales(10, MONTH, TOKEN));
        denies(() -> facade.exportVoided(10, MONTH, TOKEN));
    }

    @Test
    void thereIsNoFileForAFutureMonthWithoutRowsOrWithoutTaxId() {
        rejects(SalesTaxReportErrors.FUTURE_MONTH, () -> facade.getSalesReport(10, MONTH.plusMonths(1), TOKEN));
        rejects(SalesTaxReportErrors.FUTURE_MONTH, () -> facade.getVoidedReport(10, MONTH.plusMonths(1), TOKEN));
        rejects(SalesTaxReportErrors.WITHOUT_ROWS, () -> facade.exportSales(10, MONTH, TOKEN));
        company("12345");
        rejects(SalesTaxReportErrors.WITHOUT_TAX_ID, () -> facade.exportSales(10, MONTH, TOKEN));
        rejects(SalesTaxReportErrors.WITHOUT_TAX_ID, () -> facade.exportVoided(10, MONTH, TOKEN));
    }

    @Test
    void the608AdmitsUpTo4999Numbers() {
        voids(1, 4_999);
        assertEquals(4_999, facade.exportVoided(10, MONTH, TOKEN).records());
        voids(1, 99_999_999);
        rejects("month: reportTooManyRows(max=4999)", () -> facade.exportVoided(10, MONTH, TOKEN));
    }
}
