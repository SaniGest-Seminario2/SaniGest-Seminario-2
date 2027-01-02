package com.sanigest.billing.utils.facade;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.sanigest.authorization.client.CompanyPermissionClient;
import com.sanigest.authorization.client.CurrentUserResolver;
import com.sanigest.billing.client.InvoiceSenderClient;
import com.sanigest.billing.client.provider.ElectronicInvoicing;
import com.sanigest.billing.enums.type.VoidType;
import com.sanigest.billing.repository.ElectronicSimulationRepository;
import com.sanigest.billing.repository.sequence.NcfSequence;
import com.sanigest.billing.service.VoidedRangeService;
import com.sanigest.billing.utils.time.BusinessCalendar;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The DGII's voiding type: required in traditional series and only in them. */
class FiscalSequenceFacadeTest {

    private static final String TOKEN = "Bearer t";

    private final CompanyPermissionClient permissions = mock(CompanyPermissionClient.class);
    private final ElectronicInvoicing electronic = mock(ElectronicInvoicing.class);
    private final VoidedRangeService voids = mock(VoidedRangeService.class);
    private final FiscalSequenceFacade facade = new FiscalSequenceFacade(permissions,
        mock(NcfSequence.class), mock(ElectronicSimulationRepository.class), electronic, mock(BusinessCalendar.class),
        mock(CurrentUserResolver.class, RETURNS_DEEP_STUBS), mock(InvoiceSenderClient.class, RETURNS_DEEP_STUBS), voids);

    @BeforeEach
    void electronicAvailable() {
        when(electronic.available()).thenReturn(true);
        grant("DGII_MODULES", "COMPANY_SETTINGS_READ", "COMPANY_SETTINGS_UPDATE");
    }

    private void grant(String... granted) {
        when(permissions.grantedPermissions(eq(10L), anyCollection(), eq(TOKEN))).thenReturn(Set.of(granted));
    }

    @Test
    void aCompanyOutsideTheDgiiHasNoReceiptRanges() {
        grant("COMPANY_SETTINGS_READ", "COMPANY_SETTINGS_UPDATE");
        assertEquals(ErrorCode.PERMISSION_DENIED, assertThrows(ServiceException.class, () -> facade.get(10, TOKEN)).getCode());
        assertEquals(ErrorCode.PERMISSION_DENIED,
            assertThrows(ServiceException.class, () -> facade.voidRange(10, "B01", 1, 5, "Robo", "10", TOKEN)).getCode());
        verifyNoInteractions(voids);
    }

    private String rejected(String series, String type) {
        return assertThrows(ServiceException.class, () -> facade.voidRange(10, series, 1, 5, "Robo", type, TOKEN)).getMessage();
    }

    @Test
    void theTypeIsRequiredOnlyInATraditionalSeries() {
        assertEquals("dgiiType: required", rejected("B01", ""));
        // 05: product change. It belongs to an already issued invoice.
        assertEquals("dgiiType: valueNotAllowedList(values=01, 02, 03, 08, 09, 10)", rejected("B01", "05"));
        assertEquals("dgiiType: onlyTraditionalSeries", rejected("E31", "01"));
        verifyNoInteractions(voids);

        facade.voidRange(10, "B01", 1, 5, "Robo", "10", TOKEN);
        verify(voids).create(eq(10L), eq("B01"), eq(1L), eq(5L), eq("Robo"), eq(VoidType.LOST_OR_STOLEN), isNull(), any(), any());
        facade.voidRange(10, "E31", 1, 5, "Robo", "", TOKEN);
        verify(voids).create(eq(10L), eq("E31"), eq(1L), eq(5L), eq("Robo"), isNull(), any(), any(), any());
    }
}
