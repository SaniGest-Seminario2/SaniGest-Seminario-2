package com.sanigest.purchasing.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.sanigest.authorization.CompanyPermissionClient;
import com.sanigest.authorization.CurrentUserIdentity;
import com.sanigest.authorization.CurrentUserResolver;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.grpc.company.ClosedMonths;
import com.sanigest.purchasing.config.BusinessCalendar;
import com.sanigest.purchasing.dtos.CashPayment;
import com.sanigest.purchasing.dtos.ReceptionLineCommand;
import com.sanigest.purchasing.dtos.RegisterSupplierNoteCommand;
import com.sanigest.purchasing.entity.AddedTaxes;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.enums.PurchaseType;
import com.sanigest.purchasing.enums.SupplierNoteKind;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Recording a note requires the edit permission of the document's type and an open month. */
class SupplierNoteFacadeTest {

    private static final String TOKEN = "Bearer t";
    private static final UUID ID = UUID.fromString("a1b2c3d4-e5f6-4a7b-8c9d-0e1f2a3b4c5d");
    private static final LocalDate TODAY = LocalDate.of(2026, 3, 10);
    private static final RegisterSupplierNoteCommand COMMAND = new RegisterSupplierNoteCommand(10, ID, 0,
        SupplierNoteKind.CREDIT, "B0400000001", TODAY, "Dañada", BigDecimal.TEN, BigDecimal.ZERO, BigDecimal.ZERO,
        AddedTaxes.NONE,
        List.of(), new CashPayment(null, null, null), ID, null, false);

    private final CurrentUserResolver users = mock(CurrentUserResolver.class);
    private final CompanyPermissionClient permissions = mock(CompanyPermissionClient.class);
    private final com.sanigest.purchasing.client.CatalogProductClient products =
        mock(com.sanigest.purchasing.client.CatalogProductClient.class);
    private final PurchaseFacade purchases = mock(PurchaseFacade.class);
    private final PurchaseService purchaseService = mock(PurchaseService.class);
    private final SupplierNoteService service = mock(SupplierNoteService.class);
    private final BusinessCalendar calendar = mock(BusinessCalendar.class);
    private final SupplierNoteFacade facade = new SupplierNoteFacade(users, permissions, products, purchases, purchaseService,
        service, calendar);

    @BeforeEach
    void setUp() {
        var expense = mock(Purchase.class);
        when(expense.getType()).thenReturn(PurchaseType.EXPENSE);
        when(purchaseService.get(10, ID)).thenReturn(expense);
        when(users.resolve(TOKEN)).thenReturn(new CurrentUserIdentity(ID, "Ana"));
        when(service.findByIdempotencyKey(10, ID)).thenReturn(Optional.empty());
        when(calendar.today()).thenReturn(TODAY);
    }

    private void granted(LocalDate closedThrough, String... names) {
        when(permissions.requestGrant(anyLong(), any(), any())).thenReturn(
            new CompanyPermissionClient.Grant(Set.of(names), new ClosedMonths(closedThrough), 0, false));
    }

    private void denied() {
        assertEquals(ErrorCode.PERMISSION_DENIED,
            assertThrows(ServiceException.class, () -> facade.register(COMMAND, TOKEN)).getCode());
        verify(service, never()).register(any(), any(), any(), any());
    }

    @Test
    void withoutAnyPermissionTheDocumentIsNotEvenLookedUp() {
        granted(null);
        denied();
        verifyNoInteractions(purchaseService);
    }

    @Test
    void theOtherTypesPermissionIsNotEnough() {
        granted(null, "PURCHASES_UPDATE");
        denied();
    }

    @Test
    void aNoteIsNotRegisteredInAClosedMonth() {
        granted(TODAY, "EXPENSES_UPDATE");
        assertThrows(ServiceException.class, () -> facade.register(COMMAND, TOKEN));
        verify(service, never()).register(any(), any(), any(), any());
    }

    @Test
    void registersWithThePermissionOfItsType() {
        granted(null, "EXPENSES_UPDATE");
        facade.register(COMMAND, TOKEN);
        verify(service).register(eq(COMMAND), eq(ID), any(), eq(TODAY));
    }

    /** S1 is there, S2 in another warehouse, S3 set aside for a sale and S4 already sold. */
    @Test
    void theSerialsReturnedAreInTheWarehouseTheyLeaveFrom() {
        granted(null, "EXPENSES_UPDATE");
        when(products.requireWarehouse(10, ID, TOKEN)).thenReturn(ID);
        when(products.stockedSerials(anyLong(), any(), any(), any())).thenReturn(Map.of("S1", Optional.of(ID),
            "S2", Optional.of(UUID.randomUUID()), "S3", Optional.empty()));

        for (String gone : List.of("S2", "S3", "S4")) {
            var exception = assertThrows(ServiceException.class, () -> facade.register(returning("S1", gone), TOKEN));
            assertEquals("returned[0].serials: serialNotAvailable(serial=" + gone + ")", exception.getMessage());
        }
        verify(service, never()).register(any(), any(), any(), any());

        facade.register(returning("S1"), TOKEN);
        verify(service).register(any(), any(), any(), any());
    }

    private static RegisterSupplierNoteCommand returning(String... serials) {
        return new RegisterSupplierNoteCommand(10, ID, 0, SupplierNoteKind.CREDIT, "B0400000001", TODAY, "Dañada", BigDecimal.TEN,
            BigDecimal.ZERO, BigDecimal.ZERO, AddedTaxes.NONE,
            List.of(new ReceptionLineCommand(ID, new BigDecimal(serials.length), null, null, List.of(serials))),
            new CashPayment(null, null, null), ID, ID, false);
    }

    @Test
    void listingFollowsTheDocumentsPermission() {
        when(purchases.get(10, ID, TOKEN)).thenThrow(new ServiceException(ErrorCode.PERMISSION_DENIED, "x"));
        assertThrows(ServiceException.class, () -> facade.list(10, ID, TOKEN));
        verifyNoInteractions(service);
    }
}
