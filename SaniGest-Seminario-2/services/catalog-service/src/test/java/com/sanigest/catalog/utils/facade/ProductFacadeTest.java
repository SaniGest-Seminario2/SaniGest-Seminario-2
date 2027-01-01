package com.sanigest.catalog.utils.facade;

import static com.sanigest.catalog.support.ProductCommands.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.sanigest.authorization.client.CompanyPermissionClient;
import com.sanigest.authorization.client.CurrentUserResolver;
import com.sanigest.authorization.dtos.CurrentUserIdentity;
import com.sanigest.catalog.client.SupplierClient;
import com.sanigest.catalog.dtos.command.UpdateProductCommand;
import com.sanigest.catalog.dtos.query.ProductQuery;
import com.sanigest.catalog.dtos.view.ProductListRow;
import com.sanigest.catalog.entity.Product;
import com.sanigest.catalog.enums.sort.ProductSort;
import com.sanigest.catalog.service.ProductService;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.paging.PageResult;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiFunction;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

class ProductFacadeTest {

    private static final String TOKEN = "Bearer t";
    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");
    private static final UUID SUPPLIER = UUID.fromString("2c1f9a3e-5b7d-4e8f-9a0b-1c2d3e4f5a6b");
    private static final UUID ID = UUID.fromString("7d0c1c46-2a53-4f0e-8a39-6a2b7d1f9e10");
    private static final ProductQuery QUERY = new ProductQuery(10, 0, 20, "", "", null, null, null, ProductSort.NAME_ASC, false);

    private final CurrentUserResolver users = mock(CurrentUserResolver.class);
    private final CompanyPermissionClient permissions = mock(CompanyPermissionClient.class);
    private final SupplierClient suppliers = mock(SupplierClient.class);
    private final ProductService service = mock(ProductService.class);
    private final ProductFacade facade = new ProductFacade(users, permissions, suppliers, service);

    @BeforeEach
    void actor() {
        when(users.resolve(TOKEN)).thenReturn(new CurrentUserIdentity(ACTOR, "Ana"));
        grant("PRODUCTS_READ", "PRODUCTS_COST_READ");
    }

    private void grant(String... granted) {
        when(permissions.grantedPermissions(eq(10L), any(), eq(TOKEN))).thenReturn(Set.of(granted));
    }

    @Test
    void createAuthorizesThenChecksTheSupplierThenPersists() {
        var command = withSupplier(service(10, "Consultoría", null), SUPPLIER);
        when(suppliers.requireName(10, SUPPLIER, TOKEN)).thenReturn("Sol");
        when(service.create(command, ACTOR)).thenReturn(stored(SUPPLIER));

        assertEquals("Sol", facade.create(command, TOKEN).mainSupplierName());

        InOrder order = inOrder(users, permissions, suppliers, service);
        order.verify(users).resolve(TOKEN);
        order.verify(permissions).requirePermission(10, "PRODUCTS_CREATE", TOKEN);
        order.verify(suppliers).requireName(10, SUPPLIER, TOKEN);
        order.verify(service).create(command, ACTOR);
    }

    @Test
    void importAppliesTheRulesOfTheCreationToEveryRow() {
        var rows = List.of(service(10, "A", null), tracked(10, "B", "B", "1", "1"));
        facade.importAll(10, rows, false, TOKEN);
        verify(permissions).requirePermission(10, "PRODUCTS_CREATE", TOKEN);
        verify(service).importAll(10, rows, ACTOR, false);

        var invalid = List.of(rows.get(0), tracked(10, "C", null, "1", null));
        var exception = assertThrows(ServiceException.class, () -> facade.importAll(10, invalid, false, TOKEN));
        assertEquals("rows[1].minStock: required", exception.getMessage());
        var withSupplier = List.of(withSupplier(rows.get(0), SUPPLIER));
        assertThrows(ServiceException.class, () -> facade.importAll(10, withSupplier, false, TOKEN));
        verifyNoMoreInteractions(service);
        verifyNoInteractions(suppliers);
    }

    @Test
    void unknownSupplierNeverPersists() {
        when(suppliers.requireName(10, SUPPLIER, TOKEN))
            .thenThrow(new ServiceException(ErrorCode.INVALID_ARGUMENT, "mainSupplierId: x"));
        assertThrows(ServiceException.class,
            () -> facade.create(withSupplier(service(10, "X", null), SUPPLIER), TOKEN));
        verifyNoInteractions(service);
    }

    @Test
    void readsRequireProductsReadWithoutResolvingTheActor() {
        when(service.get(10, ID)).thenReturn(stored(null));
        facade.list(QUERY, TOKEN, ProductListRow::product);
        facade.getSummary(10, TOKEN);
        facade.get(10, ID, TOKEN);
        verify(permissions, times(2)).grantedPermissions(10, Set.of("PRODUCTS_READ", "PRODUCTS_COST_READ"), TOKEN);
        verify(permissions).requirePermission(10, "PRODUCTS_READ", TOKEN);
        verifyNoInteractions(users, suppliers);
    }

    @Test
    void theFilterOfWhatHasNoCostRequiresSeeingTheCosts() {
        var query = new ProductQuery(10, 0, 20, "", "", null, null, null, ProductSort.NAME_ASC, true);
        doThrow(new ServiceException(ErrorCode.PERMISSION_DENIED, "x"))
            .when(permissions).requirePermission(10, "PRODUCTS_COST_READ", TOKEN);
        assertThrows(ServiceException.class, () -> facade.list(query, TOKEN, ProductListRow::product));
        verifyNoInteractions(service);
    }

    @Test
    void costIsOnlyVisibleWithItsPermission() {
        when(service.get(10, ID)).thenReturn(stored(null));
        when(service.list(eq(QUERY), any())).thenAnswer(call -> {
            BiFunction<Product, Integer, Object> mapper = call.getArgument(1);
            return new PageResult<>(List.of(mapper.apply(stored(null), 0)), 0, 20, 1, 1);
        });
        assertTrue(facade.get(10, ID, TOKEN).costVisible());
        assertEquals(List.of(true), facade.list(QUERY, TOKEN, ProductListRow::costVisible).items());

        grant("PRODUCTS_READ");
        assertFalse(facade.get(10, ID, TOKEN).costVisible());
        assertEquals(List.of(false), facade.list(QUERY, TOKEN, ProductListRow::costVisible).items());
    }

    @Test
    void costPermissionAloneDoesNotGrantReading() {
        grant("PRODUCTS_COST_READ");
        assertThrows(ServiceException.class, () -> facade.get(10, ID, TOKEN));
        assertThrows(ServiceException.class, () -> facade.list(QUERY, TOKEN, ProductListRow::product));
        verifyNoInteractions(service);
    }

    @Test
    void deniedActorNeverReachesTheDatabaseNorTheSupplier() {
        doThrow(new ServiceException(ErrorCode.PERMISSION_DENIED, "No"))
            .when(permissions).requirePermission(eq(10L), any(), eq(TOKEN));
        grant();
        var command = withSupplier(service(10, "X", null), SUPPLIER);

        assertThrows(ServiceException.class, () -> facade.create(command, TOKEN));
        assertThrows(ServiceException.class, () -> facade.list(QUERY, TOKEN, ProductListRow::product));
        assertThrows(ServiceException.class, () -> facade.getSummary(10, TOKEN));
        assertThrows(ServiceException.class, () -> facade.get(10, ID, TOKEN));
        assertThrows(ServiceException.class, () -> facade.update(new UpdateProductCommand(ID, 0, command), TOKEN));
        verifyNoInteractions(service, suppliers);
    }

    @Test
    void detailIsReturnedEvenWithoutTheSupplierName() {
        when(service.get(10, ID)).thenReturn(stored(SUPPLIER));
        when(suppliers.findName(10, SUPPLIER, TOKEN)).thenReturn(null);
        assertNull(facade.get(10, ID, TOKEN).mainSupplierName());
    }

    @Test
    void updateOnlyChecksTheSupplierWhenItChanges() {
        var command = new UpdateProductCommand(ID, 3, withSupplier(service(10, "X", "A"), SUPPLIER));
        when(users.resolve(TOKEN)).thenReturn(new CurrentUserIdentity(ACTOR, "Ana"));
        when(service.update(command, ACTOR)).thenReturn(stored(SUPPLIER));

        when(service.get(10, ID)).thenReturn(stored(SUPPLIER));
        facade.update(command, TOKEN);
        verify(permissions).requirePermission(10, "PRODUCTS_UPDATE", TOKEN);
        verify(suppliers, never()).requireName(anyLong(), any(), any());

        when(service.get(10, ID)).thenReturn(stored(null));
        when(suppliers.requireName(10, SUPPLIER, TOKEN)).thenReturn("Sol");
        assertEquals("Sol", facade.update(command, TOKEN).mainSupplierName());
    }

    @Test
    void invalidBusinessRulesFailBeforeAnyRemoteCall() {
        var invalid = tracked(10, "X", null, "1", "1");
        var command = new com.sanigest.catalog.dtos.command.CreateProductCommand(10,
            com.sanigest.catalog.enums.type.ProductType.SERVICE, "X", null, null, null, null, invalid.unit(), null, invalid.cost(),
            invalid.price(), invalid.taxRate(), invalid.taxExempt(), false, null, null, null, null, null, null, invalid.status(), true, true, null, null);
        assertThrows(ServiceException.class, () -> facade.create(command, TOKEN));
        assertThrows(ServiceException.class, () -> facade.update(new UpdateProductCommand(ID, 0, command), TOKEN));
        verifyNoInteractions(users, permissions, suppliers, service);
    }

    private static Product stored(UUID supplierId) {
        return Product.create(withSupplier(service(10, "X", "A"), supplierId), "A", ACTOR);
    }
}
