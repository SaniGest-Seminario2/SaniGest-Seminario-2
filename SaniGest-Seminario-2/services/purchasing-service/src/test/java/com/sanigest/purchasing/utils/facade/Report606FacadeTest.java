package com.sanigest.purchasing.utils.facade;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.sanigest.authorization.client.CompanyPermissionClient;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.purchasing.client.CompanyTaxIdClient;
import com.sanigest.purchasing.dtos.report.Report606;
import com.sanigest.purchasing.exceptions.Report606Errors;
import com.sanigest.purchasing.service.Report606Service;
import com.sanigest.purchasing.utils.time.BusinessCalendar;

import java.time.Clock;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Who sees and who downloads the 606, and when there is no file. */
class Report606FacadeTest {

    private static final String TOKEN = "Bearer t";
    private static final YearMonth MONTH = YearMonth.parse("2026-12");

    private final CompanyPermissionClient permissions = mock(CompanyPermissionClient.class);
    private final CompanyTaxIdClient companies = mock(CompanyTaxIdClient.class);
    private final Report606Service service = mock(Report606Service.class);
    /** December 31 at 22:00 in Santo Domingo: in UTC it is already January. */
    private final Report606Facade facade = new Report606Facade(permissions, companies, service,
        new BusinessCalendar(Clock.fixed(Instant.parse("2027-01-01T02:00:00Z"), ZoneOffset.UTC)));

    @BeforeEach
    void company() {
        when(companies.taxId(10, TOKEN)).thenReturn("401007551");
        when(service.buildReport(anyLong(), any(), any())).thenReturn(new Report606(MONTH, "401007551", List.of(), null,
            List.of(), 0, List.of()));
    }

    private void grant(String... granted) {
        when(permissions.grantedPermissions(eq(10L), anyCollection(), eq(TOKEN))).thenReturn(Set.of(granted));
    }

    private static ServiceException rejects(org.junit.jupiter.api.function.Executable action) {
        return assertThrows(ServiceException.class, action);
    }

    @Test
    void aPartialReportIsNeverShown() {
        grant("DGII_MODULES", "REPORTS_READ", "PURCHASES_READ");
        assertEquals(ErrorCode.PERMISSION_DENIED, rejects(() -> facade.get(10, MONTH, TOKEN)).getCode());
        verify(service, never()).buildReport(anyLong(), any(), any());
    }

    @Test
    void aCompanyOutsideTheDgiiHasNoFormat() {
        grant("REPORTS_READ", "PURCHASES_READ", "EXPENSES_READ", "REPORTS_EXPORT");
        assertEquals(ErrorCode.PERMISSION_DENIED, rejects(() -> facade.get(10, MONTH, TOKEN)).getCode());
        assertEquals(ErrorCode.PERMISSION_DENIED, rejects(() -> facade.getPurchasesIt1(10, MONTH, TOKEN)).getCode());
    }

    @Test
    void theFileAlsoRequiresExport() {
        grant("DGII_MODULES", "REPORTS_READ", "PURCHASES_READ", "EXPENSES_READ");
        assertSame(MONTH, facade.get(10, MONTH, TOKEN).month());
        assertEquals(ErrorCode.PERMISSION_DENIED, rejects(() -> facade.export(10, MONTH, TOKEN)).getCode());
    }

    @Test
    void thereIsNoFileForAFutureMonthWithoutRowsOrWithoutTaxId() {
        grant("DGII_MODULES", "REPORTS_READ", "PURCHASES_READ", "EXPENSES_READ", "REPORTS_EXPORT");
        assertEquals(Report606Errors.FUTURE_MONTH, rejects(() -> facade.get(10, MONTH.plusMonths(1), TOKEN)).getMessage());
        assertEquals(Report606Errors.WITHOUT_ROWS, rejects(() -> facade.export(10, MONTH, TOKEN)).getMessage());
        when(service.buildReport(anyLong(), any(), any()))
            .thenReturn(new Report606(MONTH, null, List.of(), null, List.of(), 0,
            List.of()));
        assertEquals(Report606Errors.WITHOUT_TAX_ID, rejects(() -> facade.export(10, MONTH, TOKEN)).getMessage());
    }
}
