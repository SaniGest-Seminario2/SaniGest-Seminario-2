package com.sanigest.purchasing.utils.facade;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.sanigest.authorization.client.CompanyPermissionClient;
import com.sanigest.authorization.client.CurrentUserResolver;
import com.sanigest.authorization.dtos.CurrentUserIdentity;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.purchasing.dtos.command.ReceptionLineCommand;
import com.sanigest.purchasing.dtos.command.RegisterReceptionCommand;
import com.sanigest.purchasing.dtos.integration.CatalogProduct;
import com.sanigest.purchasing.service.ReceptionService;
import com.sanigest.purchasing.utils.time.BusinessCalendar;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

/** Viewing the receipts of goods requires PURCHASES_READ; recording them, PURCHASES_UPDATE. */
class ReceptionFacadeTest {

    private static final String TOKEN = "Bearer t";
    private static final UUID ID = UUID.fromString("a1b2c3d4-e5f6-4a7b-8c9d-0e1f2a3b4c5d");
    private static final UUID WAREHOUSE = UUID.fromString("0b7e1d52-6a3c-4f18-9d24-5c8e7f1a2b3c");
    private static final LocalDate TODAY = LocalDate.of(2026, 3, 10);

    private final CurrentUserResolver users = mock(CurrentUserResolver.class);
    private final CompanyPermissionClient permissions = mock(CompanyPermissionClient.class);
    private final com.sanigest.purchasing.client.CatalogProductClient products =
        mock(com.sanigest.purchasing.client.CatalogProductClient.class);
    private final ReceptionService service = mock(ReceptionService.class);
    private final BusinessCalendar calendar = mock(BusinessCalendar.class);
    private final ReceptionFacade facade = new ReceptionFacade(users, permissions, products, service, calendar);

    private static RegisterReceptionCommand command() {
        return new RegisterReceptionCommand(10, ID, TODAY, null, List.of(new ReceptionLineCommand(ID, BigDecimal.ONE)), 0,
            ID, null);
    }

    private void closedThrough(LocalDate date) {
        when(permissions.requirePermission(anyLong(), any(), any()))
            .thenReturn(new com.sanigest.grpc.company.ClosedMonths(date));
    }

    @Test
    void aReceptionIsNotRegisteredInAClosedMonth() {
        when(users.resolve(TOKEN)).thenReturn(new CurrentUserIdentity(ID, "Ana"));
        closedThrough(TODAY);
        assertThrows(ServiceException.class, () -> facade.register(command(), TOKEN));
        verify(service, never()).register(any(), any(), any(), any());
    }

    @Test
    void eachOperationChecksItsPermission() {
        when(users.resolve(TOKEN)).thenReturn(new CurrentUserIdentity(ID, "Ana"));
        closedThrough(null);
        when(calendar.today()).thenReturn(TODAY);

        facade.list(10, ID, TOKEN);
        verify(permissions).requirePermission(10, "PURCHASES_READ", TOKEN);

        facade.register(command(), TOKEN);
        verify(permissions).requirePermission(10, "PURCHASES_UPDATE", TOKEN);
        verify(service).register(any(), eq(ID), eq("Ana"), eq(TODAY));
    }

    @Test
    void withoutPermissionNothingIsRegistered() {
        when(users.resolve(TOKEN)).thenReturn(new CurrentUserIdentity(ID, "Ana"));
        doThrow(new ServiceException(ErrorCode.PERMISSION_DENIED, "x")).when(permissions)
            .requirePermission(10, "PURCHASES_UPDATE", TOKEN);

        assertThrows(ServiceException.class, () -> facade.register(command(), TOKEN));
        verifyNoInteractions(service);
    }

    /** The purchase's warehouse unless the reception says another one, and always the one Catalog Service confirms. */
    @Test
    void theGoodsEnterTheWarehouseOfThePurchaseUnlessAnotherOneIsChosen() {
        when(users.resolve(TOKEN)).thenReturn(new CurrentUserIdentity(ID, "Ana"));
        closedThrough(null);
        when(calendar.today()).thenReturn(TODAY);
        when(service.warehouseOf(10, ID)).thenReturn(java.util.Optional.of(WAREHOUSE));
        when(products.requireWarehouse(anyLong(), any(), any())).thenAnswer(call -> call.getArgument(1));

        facade.register(command(), TOKEN);
        verify(service).register(eq(command().withWarehouse(WAREHOUSE)), any(), any(), any());

        facade.register(command().withWarehouse(ID), TOKEN);
        verify(service).register(eq(command().withWarehouse(ID)), any(), any(), any());
    }

    @Test
    void onlyAProductByLotSaysItsLotAndItMust() {
        when(users.resolve(TOKEN)).thenReturn(new CurrentUserIdentity(ID, "Ana"));
        closedThrough(null);
        when(products.find(10, ID, TOKEN)).thenReturn(java.util.Optional.of(new CatalogProduct("Leche", true, true, true)));
        when(products.find(10, WAREHOUSE, TOKEN)).thenReturn(java.util.Optional.of(new CatalogProduct("Papel", true, true)));
        var command = new RegisterReceptionCommand(10, ID, TODAY, null, List.of(new ReceptionLineCommand(ID, BigDecimal.ONE),
            new ReceptionLineCommand(ID, BigDecimal.ONE, "MAY", null), new ReceptionLineCommand(WAREHOUSE, BigDecimal.ONE, "MAY", null)),
            0, ID, null);

        var error = assertThrows(ServiceException.class, () -> facade.register(command, TOKEN));
        assertEquals("lines[0].lot: lotRequired; lines[2].lot: lotNotTracked", error.getMessage());
        verify(service, never()).register(any(), any(), any(), any());
    }

    @Test
    void aSerializedProductSaysOneForEachUnitThatIsNotInStock() {
        when(users.resolve(TOKEN)).thenReturn(new CurrentUserIdentity(ID, "Ana"));
        closedThrough(null);
        when(products.find(10, ID, TOKEN)).thenReturn(java.util.Optional.of(new CatalogProduct("Laptop", true, true, false, true, null)));
        when(products.find(10, WAREHOUSE, TOKEN)).thenReturn(java.util.Optional.of(new CatalogProduct("Papel", true, true)));
        when(products.stockedSerials(10, ID, List.of("S1", "S2"), TOKEN))
            .thenReturn(java.util.Map.of("S2", java.util.Optional.empty()));

        assertEquals("lines[0].serials: serialsMustMatch(quantity=2); lines[1].serials: serialNotTracked",
            rejected(serials(ID, "2"), serials(WAREHOUSE, "1", "S1")));
        assertEquals("lines[0].quantity: mustBeInteger", rejected(serials(ID, "1.5", "S1")));
        assertEquals("lines[0].serials: serialAlreadyInStock(serial=S2)", rejected(serials(ID, "2", "S1", "S2")));
        verify(service, never()).register(any(), any(), any(), any());

        facade.register(new RegisterReceptionCommand(10, ID, TODAY, null, List.of(serials(ID, "1", "S1")), 0, ID, null), TOKEN);
        verify(service).register(any(), any(), any(), any());
    }

    private String rejected(ReceptionLineCommand... lines) {
        var command = new RegisterReceptionCommand(10, ID, TODAY, null, List.of(lines), 0, ID, null);
        return assertThrows(ServiceException.class, () -> facade.register(command, TOKEN)).getMessage();
    }

    private static ReceptionLineCommand serials(java.util.UUID product, String quantity, String... serials) {
        return new ReceptionLineCommand(product, new BigDecimal(quantity), null, null, List.of(serials));
    }

    @Test
    void aWarehouseOfAnotherCompanyRegistersNothing() {
        when(users.resolve(TOKEN)).thenReturn(new CurrentUserIdentity(ID, "Ana"));
        closedThrough(null);
        when(products.requireWarehouse(10, WAREHOUSE, TOKEN))
            .thenThrow(new ServiceException(ErrorCode.INVALID_ARGUMENT, "warehouseId: x"));

        assertThrows(ServiceException.class, () -> facade.register(command().withWarehouse(WAREHOUSE), TOKEN));
        verify(service, never()).register(any(), any(), any(), any());
    }
}
