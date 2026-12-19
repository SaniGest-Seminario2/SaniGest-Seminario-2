package com.sanigest.catalog.service;

import static com.sanigest.catalog.support.ProductCommands.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.sanigest.catalog.client.CompanyPermissionClient;
import com.sanigest.catalog.client.CurrentUserResolver;
import com.sanigest.catalog.client.SupplierClient;
import com.sanigest.catalog.dtos.CurrentUserIdentity;
import com.sanigest.catalog.dtos.ProductQuery;
import com.sanigest.catalog.dtos.UpdateProductCommand;
import com.sanigest.catalog.entity.Product;
import com.sanigest.catalog.enums.ProductSort;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

class ProductFacadeTest {

    private static final String TOKEN = "Bearer t";
    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");
    private static final UUID SUPPLIER = UUID.fromString("2c1f9a3e-5b7d-4e8f-9a0b-1c2d3e4f5a6b");
    private static final UUID ID = UUID.fromString("7d0c1c46-2a53-4f0e-8a39-6a2b7d1f9e10");
    private static final ProductQuery QUERY = new ProductQuery(10, 0, 20, "", null, null, null, ProductSort.NAME_ASC);

    private final CurrentUserResolver users = mock(CurrentUserResolver.class);
    private final CompanyPermissionClient permissions = mock(CompanyPermissionClient.class);
    private final SupplierClient suppliers = mock(SupplierClient.class);
    private final ProductService service = mock(ProductService.class);
    private final ProductFacade facade = new ProductFacade(users, permissions, suppliers, service);

    @BeforeEach
    void actor() {
        when(users.resolve(TOKEN)).thenReturn(new CurrentUserIdentity(ACTOR));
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
        facade.list(QUERY, TOKEN, p -> p);
        facade.summary(10, TOKEN);
        facade.get(10, ID, TOKEN);
        verify(permissions, times(3)).requirePermission(10, "PRODUCTS_READ", TOKEN);
        verifyNoInteractions(users, suppliers);
    }

    @Test
    void deniedActorNeverReachesTheDatabaseNorTheSupplier() {
        doThrow(new ServiceException(ErrorCode.PERMISSION_DENIED, "No"))
            .when(permissions).requirePermission(eq(10L), any(), eq(TOKEN));
        var command = withSupplier(service(10, "X", null), SUPPLIER);

        assertThrows(ServiceException.class, () -> facade.create(command, TOKEN));
        assertThrows(ServiceException.class, () -> facade.list(QUERY, TOKEN, p -> p));
        assertThrows(ServiceException.class, () -> facade.summary(10, TOKEN));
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
        when(service.update(command)).thenReturn(stored(SUPPLIER));

        when(service.get(10, ID)).thenReturn(stored(SUPPLIER));
        facade.update(command, TOKEN);
        verify(permissions).requirePermission(10, "PRODUCTS_UPDATE", TOKEN);
        verify(suppliers, never()).requireName(anyLong(), any(), any());

        when(service.get(10, ID)).thenReturn(stored(null));
        when(suppliers.requireName(10, SUPPLIER, TOKEN)).thenReturn("Sol");
        assertEquals("Sol", facade.update(command, TOKEN).mainSupplierName());
        verifyNoInteractions(users);
    }

    @Test
    void invalidBusinessRulesFailBeforeAnyRemoteCall() {
        var invalid = tracked(10, "X", null, "1", "1");
        var command = new com.sanigest.catalog.dtos.CreateProductCommand(10,
            com.sanigest.catalog.enums.ProductType.SERVICE, "X", null, null, null, invalid.unit(), null, invalid.cost(),
            invalid.price(), invalid.taxRate(), false, null, null, null, null, null, invalid.status(), true, true);
        assertThrows(ServiceException.class, () -> facade.create(command, TOKEN));
        assertThrows(ServiceException.class, () -> facade.update(new UpdateProductCommand(ID, 0, command), TOKEN));
        verifyNoInteractions(users, permissions, suppliers, service);
    }

    private static Product stored(UUID supplierId) {
        return Product.create(withSupplier(service(10, "X", "A"), supplierId), "A", ACTOR);
    }
}
