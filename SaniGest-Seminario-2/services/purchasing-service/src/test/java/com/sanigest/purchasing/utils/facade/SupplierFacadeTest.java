package com.sanigest.purchasing.utils.facade;

import static com.sanigest.purchasing.support.SupplierCommands.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.sanigest.authorization.client.CompanyPermissionClient;
import com.sanigest.authorization.client.CurrentUserResolver;
import com.sanigest.authorization.dtos.CurrentUserIdentity;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.purchasing.dtos.command.UpdateSupplierCommand;
import com.sanigest.purchasing.enums.type.PurchaseType;
import com.sanigest.purchasing.service.SupplierService;

import java.math.BigDecimal;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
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
        when(users.resolve(TOKEN)).thenReturn(new CurrentUserIdentity(ACTOR, "Ana"));

        facade.create(cash(10, "4-01-00755-1"), TOKEN);

        InOrder order = inOrder(users, permissions, service);
        order.verify(users).resolve(TOKEN);
        order.verify(permissions).requirePermission(10, "SUPPLIERS_CREATE", TOKEN);
        order.verify(service).create(argThat(command -> RNC.equals(command.taxId())), eq(ACTOR));
    }

    @Test
    void deniedActorNeverPersists() {
        when(users.resolve(TOKEN)).thenReturn(new CurrentUserIdentity(ACTOR, "Ana"));
        doThrow(new ServiceException(ErrorCode.PERMISSION_DENIED, "No"))
            .when(permissions).requirePermission(10, "SUPPLIERS_CREATE", TOKEN);

        var exception = assertThrows(ServiceException.class, () -> facade.create(cash(10, RNC), TOKEN));
        assertEquals(ErrorCode.PERMISSION_DENIED, exception.getCode());
        verifyNoInteractions(service);
    }

    @Test
    void importAuthorizesOnceAndNormalizesEveryRow() {
        when(users.resolve(TOKEN)).thenReturn(new CurrentUserIdentity(ACTOR, "Ana"));

        facade.importAll(10, List.of(cash(10, "4-01-00755-1"), cash(10, CEDULA)), false, TOKEN);

        verify(permissions).requirePermission(10, "SUPPLIERS_CREATE", TOKEN);
        verify(service).importAll(10, List.of(cash(10, RNC), cash(10, CEDULA)), ACTOR, false);
    }

    @Test
    void importWithAnInvalidRowOrWithoutPermissionNeverPersists() {
        var exception = assertThrows(ServiceException.class,
            () -> facade.importAll(10, List.of(cash(10, RNC), cash(10, null)), false, TOKEN));
        assertEquals("rows[1].taxId: required", exception.getMessage());

        when(users.resolve(TOKEN)).thenReturn(new CurrentUserIdentity(ACTOR, "Ana"));
        doThrow(new ServiceException(ErrorCode.PERMISSION_DENIED, "No"))
            .when(permissions).requirePermission(10, "SUPPLIERS_CREATE", TOKEN);
        assertThrows(ServiceException.class, () -> facade.importAll(10, List.of(cash(10, RNC)), true, TOKEN));
        verifyNoInteractions(service);
    }

    @Test
    void listAuthorizesSuppliersReadWithoutResolvingTheActor() {
        var query = new com.sanigest.purchasing.dtos.query.SupplierQuery(10, 0, 20, "", null,
            com.sanigest.purchasing.enums.sort.SupplierSort.NAME_ASC);

        grant("SUPPLIERS_READ");

        facade.list(query, TOKEN, (supplier, owed) -> supplier);

        // Without PAYABLES_READ there are no visible types: the balance is not queried.
        verify(service).list(eq(query), eq(Set.of()), any());
        verifyNoInteractions(users);
    }

    @Test
    void deniedListNeverQueries() {
        grant("PAYABLES_READ", "PURCHASES_READ");
        var query = new com.sanigest.purchasing.dtos.query.SupplierQuery(10, 0, 20, "", null,
            com.sanigest.purchasing.enums.sort.SupplierSort.NAME_ASC);

        assertThrows(ServiceException.class, () -> facade.list(query, TOKEN, (supplier, owed) -> supplier));
        verifyNoInteractions(service);
    }

    @Test
    void invalidBusinessRulesFailBeforeAnyRemoteCall() {
        assertThrows(ServiceException.class, () -> facade.create(cash(10, "123"), TOKEN));
        verifyNoInteractions(users, permissions, service);
    }

    @Test
    void getAuthorizesSuppliersReadBeforeQuerying() {
        UUID id = UUID.randomUUID();
        grant("SUPPLIERS_READ");
        facade.get(10, id, TOKEN);

        verify(service).get(10, id);
        verifyNoInteractions(users);
    }

    @Test
    void updateAuthorizesSuppliersUpdateAndPersistsNormalizedValues() {
        UUID id = UUID.randomUUID();
        grant("SUPPLIERS_UPDATE");
        when(users.resolve(TOKEN)).thenReturn(new CurrentUserIdentity(ACTOR, "Ana"));
        facade.update(new UpdateSupplierCommand(id, 3, cash(10, "4-01-00755-1")), TOKEN);

        verify(service).update(new UpdateSupplierCommand(id, 3, cash(10, RNC)), ACTOR);
    }

    @Test
    void deniedGetAndUpdateNeverReachTheDatabase() {
        grant();
        UUID id = UUID.randomUUID();

        assertThrows(ServiceException.class, () -> facade.get(10, id, TOKEN));
        assertThrows(ServiceException.class,
            () -> facade.update(new UpdateSupplierCommand(id, 0, cash(10, RNC)), TOKEN));
        verifyNoInteractions(service);
    }

    /** The balance uses the rule of Cuentas por pagar: PAYABLES_READ and, per type, its read permission. */
    @Test
    void theBalanceOnlyAddsThePayableTypesTheUserCanRead() {
        UUID id = UUID.randomUUID();
        grant("SUPPLIERS_READ", "PAYABLES_READ", "PURCHASES_READ");
        when(service.getOutstandingBalance(10, id, EnumSet.of(PurchaseType.PURCHASE, PurchaseType.ASSET)))
            .thenReturn(new BigDecimal("50.00"));
        assertEquals(new BigDecimal("50.00"), facade.get(10, id, TOKEN).outstanding());

        grant("SUPPLIERS_READ", "PURCHASES_READ", "EXPENSES_READ");
        facade.get(10, id, TOKEN);
        verify(service).getOutstandingBalance(10, id, Set.of());
    }

    private void grant(String... granted) {
        when(permissions.grantedPermissions(eq(10L), any(), eq(TOKEN))).thenReturn(Set.of(granted));
    }

    @Test
    void updateAppliesTheSameBusinessRulesAsCreate() {
        assertThrows(ServiceException.class,
            () -> facade.update(new UpdateSupplierCommand(UUID.randomUUID(), 0, cash(10, "123")), TOKEN));
        verifyNoInteractions(users, permissions, service);
    }
}
