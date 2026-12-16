package com.sanigest.purchasing.service;

import static com.sanigest.purchasing.support.SupplierCommands.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.purchasing.client.CompanyPermissionClient;
import com.sanigest.purchasing.client.CurrentUserResolver;
import com.sanigest.purchasing.dtos.CurrentUserIdentity;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

class SupplierFacadeTest {

    private static final String TOKEN = "Bearer t";
    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");

    private final CurrentUserResolver users = mock(CurrentUserResolver.class);
    private final CompanyPermissionClient permissions = mock(CompanyPermissionClient.class);
    private final SupplierService service = mock(SupplierService.class);
    private final SupplierFacade facade = new SupplierFacade(users, permissions, service);

    @Test
    void authorizesSuppliersCreateBeforePersistingWithTheResolvedActor() {
        when(users.resolve(TOKEN)).thenReturn(new CurrentUserIdentity(ACTOR));

        facade.create(cash(10, "4-01-00755-1"), TOKEN);

        InOrder order = inOrder(users, permissions, service);
        order.verify(users).resolve(TOKEN);
        order.verify(permissions).requirePermission(10, "SUPPLIERS_CREATE", TOKEN);
        order.verify(service).create(argThat(c -> RNC.equals(c.taxId())), eq(ACTOR));
    }

    @Test
    void deniedActorNeverPersists() {
        when(users.resolve(TOKEN)).thenReturn(new CurrentUserIdentity(ACTOR));
        doThrow(new ServiceException(ErrorCode.PERMISSION_DENIED, "No"))
            .when(permissions).requirePermission(10, "SUPPLIERS_CREATE", TOKEN);

        var e = assertThrows(ServiceException.class, () -> facade.create(cash(10, null), TOKEN));
        assertEquals(ErrorCode.PERMISSION_DENIED, e.getCode());
        verifyNoInteractions(service);
    }

    @Test
    void listAuthorizesSuppliersReadWithoutResolvingTheActor() {
        var query = new com.sanigest.purchasing.dtos.SupplierQuery(10, 0, 20, "", null,
            com.sanigest.purchasing.enums.SupplierSort.NAME_ASC);

        facade.list(query, TOKEN, s -> s);

        InOrder order = inOrder(permissions, service);
        order.verify(permissions).requirePermission(10, "SUPPLIERS_READ", TOKEN);
        order.verify(service).list(eq(query), any());
        verifyNoInteractions(users);
    }

    @Test
    void deniedListNeverQueries() {
        doThrow(new ServiceException(ErrorCode.PERMISSION_DENIED, "No"))
            .when(permissions).requirePermission(10, "SUPPLIERS_READ", TOKEN);
        var query = new com.sanigest.purchasing.dtos.SupplierQuery(10, 0, 20, "", null,
            com.sanigest.purchasing.enums.SupplierSort.NAME_ASC);

        assertThrows(ServiceException.class, () -> facade.list(query, TOKEN, s -> s));
        verifyNoInteractions(service);
    }

    @Test
    void invalidBusinessRulesFailBeforeAnyRemoteCall() {
        assertThrows(ServiceException.class, () -> facade.create(cash(10, "123"), TOKEN));
        verifyNoInteractions(users, permissions, service);
    }
}
