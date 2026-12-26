package com.sanigest.billing.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.sanigest.billing.client.CompanyPermissionClient;
import com.sanigest.billing.client.InvoiceSenderClient;
import com.sanigest.billing.config.BusinessCalendar;
import com.sanigest.billing.enums.VoidType;
import com.sanigest.billing.repository.ElectronicSimulation;
import com.sanigest.billing.repository.NcfSequence;
import com.sanigest.billing.config.ElectronicInvoicing;
import com.sanigest.errors.ServiceException;
import com.sanigest.billing.client.CurrentUserResolver;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** El tipo de anulación de la DGII: obligatorio en las series tradicionales y solo en ellas. */
class FiscalSequenceFacadeTest {

    private static final String TOKEN = "Bearer t";

    private final ElectronicInvoicing electronic = mock(ElectronicInvoicing.class);
    private final VoidedRangeService voids = mock(VoidedRangeService.class);
    private final FiscalSequenceFacade facade = new FiscalSequenceFacade(mock(CompanyPermissionClient.class),
        mock(NcfSequence.class), mock(ElectronicSimulation.class), electronic, mock(BusinessCalendar.class),
        mock(CurrentUserResolver.class, RETURNS_DEEP_STUBS), mock(InvoiceSenderClient.class, RETURNS_DEEP_STUBS), voids);

    @BeforeEach
    void electronicAvailable() {
        when(electronic.available()).thenReturn(true);
    }

    private String rejected(String series, String type) {
        return assertThrows(ServiceException.class, () -> facade.voidRange(10, series, 1, 5, "Robo", type, TOKEN)).getMessage();
    }

    @Test
    void theTypeIsRequiredOnlyInATraditionalSeries() {
        assertEquals("dgiiType: Es obligatorio", rejected("B01", ""));
        // 05: cambio de productos. Es de una factura ya emitida.
        assertEquals("dgiiType: Valor no permitido. Valores: 01, 02, 03, 08, 09, 10", rejected("B01", "05"));
        assertEquals("dgiiType: Solo se indica en una serie tradicional", rejected("E31", "01"));
        verifyNoInteractions(voids);

        facade.voidRange(10, "B01", 1, 5, "Robo", "10", TOKEN);
        verify(voids).create(eq(10L), eq("B01"), eq(1L), eq(5L), eq("Robo"), eq(VoidType.LOST_OR_STOLEN), isNull(), any(), any());
        facade.voidRange(10, "E31", 1, 5, "Robo", "", TOKEN);
        verify(voids).create(eq(10L), eq("E31"), eq(1L), eq(5L), eq("Robo"), isNull(), any(), any(), any());
    }
}
