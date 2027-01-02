package com.sanigest.customer.utils.facade;

import static com.sanigest.customer.support.CustomerCommands.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.sanigest.authorization.client.CompanyPermissionClient;
import com.sanigest.authorization.client.CurrentUserResolver;
import com.sanigest.authorization.dtos.CurrentUserIdentity;
import com.sanigest.customer.dtos.command.UpdateCustomerCommand;
import com.sanigest.customer.service.CustomerService;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

class CustomerFacadeTest {

    private static final String TOKEN = "Bearer t";
    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");

    private final CurrentUserResolver users = mock(CurrentUserResolver.class);
    private final CompanyPermissionClient permissions = mock(CompanyPermissionClient.class);
    private final CustomerService service = mock(CustomerService.class);
    private final CustomerFacade facade = new CustomerFacade(users, permissions, service);

    @Test
    void authorizesCustomersCreateBeforePersistingWithTheResolvedActor() {
        when(users.resolve(TOKEN)).thenReturn(new CurrentUserIdentity(ACTOR, "Ana"));

        facade.create(individual(10, "001-1391820-5"), TOKEN);

        InOrder order = inOrder(users, permissions, service);
        order.verify(users).resolve(TOKEN);
        order.verify(permissions).requirePermission(10, "CUSTOMERS_CREATE", TOKEN);
        order.verify(service).create(argThat(command -> CEDULA.equals(command.taxId())), eq(ACTOR));
    }

    @Test
    void deniedActorNeverPersists() {
        when(users.resolve(TOKEN)).thenReturn(new CurrentUserIdentity(ACTOR, "Ana"));
        doThrow(new ServiceException(ErrorCode.PERMISSION_DENIED, "No"))
            .when(permissions).requirePermission(10, "CUSTOMERS_CREATE", TOKEN);

        var exception = assertThrows(ServiceException.class, () -> facade.create(individual(10, null), TOKEN));
        assertEquals(ErrorCode.PERMISSION_DENIED, exception.getCode());
        verifyNoInteractions(service);
    }

    @Test
    void invalidBusinessRulesFailBeforeAnyRemoteCall() {
        assertThrows(ServiceException.class, () -> facade.create(individual(10, "123"), TOKEN));
        verifyNoInteractions(users, permissions, service);
    }

    @Test
    void importAuthorizesOnceAndNormalizesEveryRow() {
        when(users.resolve(TOKEN)).thenReturn(new CurrentUserIdentity(ACTOR, "Ana"));

        facade.importAll(10, List.of(individual(10, "001-1391820-5"), individual(10, null)), false, TOKEN);

        verify(permissions).requirePermission(10, "CUSTOMERS_CREATE", TOKEN);
        verify(service).importAll(10, List.of(individual(10, CEDULA), individual(10, null)), ACTOR, false);
    }

    @Test
    void importWithAnInvalidRowOrWithoutPermissionNeverPersists() {
        var exception = assertThrows(ServiceException.class,
            () -> facade.importAll(10, List.of(individual(10, null), individual(10, "123")), false, TOKEN));
        assertTrue(exception.getMessage().startsWith("rows[1].taxId: "), exception.getMessage());

        when(users.resolve(TOKEN)).thenReturn(new CurrentUserIdentity(ACTOR, "Ana"));
        doThrow(new ServiceException(ErrorCode.PERMISSION_DENIED, "No"))
            .when(permissions).requirePermission(10, "CUSTOMERS_CREATE", TOKEN);
        assertThrows(ServiceException.class, () -> facade.importAll(10, List.of(individual(10, null)), true, TOKEN));
        verifyNoInteractions(service);
    }

    @Test
    void readingRequiresCustomersReadWithoutResolvingTheActor() {
        UUID id = UUID.fromString("3f2504e0-4f89-41d3-9a0c-0305e82c3301");

        facade.get(10, id, TOKEN);

        verify(permissions).requirePermission(10, "CUSTOMERS_READ", TOKEN);
        verify(service).get(10, id);
        verifyNoInteractions(users);

        doThrow(new ServiceException(ErrorCode.PERMISSION_DENIED, "No")).when(permissions).requirePermission(20, "CUSTOMERS_READ", TOKEN);
        assertThrows(ServiceException.class, () -> facade.find(20, List.of(CEDULA), List.of(), TOKEN));
        verify(service, never()).find(anyLong(), any(), any());
    }

    @Test
    void updatingRequiresCustomersUpdateAndNormalizesTheTaxId() {
        var id = UUID.randomUUID();
        when(users.resolve(TOKEN)).thenReturn(new CurrentUserIdentity(ACTOR, "Ana"));

        facade.update(new UpdateCustomerCommand(id, 3, individual(10, "001-1391820-5")), TOKEN);

        verify(permissions).requirePermission(10, "CUSTOMERS_UPDATE", TOKEN);
        verify(service).update(new UpdateCustomerCommand(id, 3, individual(10, CEDULA)), ACTOR);
    }

    @Test
    void deniedUpdateNeverPersists() {
        doThrow(new ServiceException(ErrorCode.PERMISSION_DENIED, "No"))
            .when(permissions).requirePermission(10, "CUSTOMERS_UPDATE", TOKEN);
        var command = new UpdateCustomerCommand(UUID.randomUUID(), 0, individual(10, null));

        assertThrows(ServiceException.class, () -> facade.update(command, TOKEN));
        verifyNoInteractions(service);
    }

    @Test
    void deniedReadNeverQueries() {
        doThrow(new ServiceException(ErrorCode.PERMISSION_DENIED, "No"))
            .when(permissions).requirePermission(10, "CUSTOMERS_READ", TOKEN);

        assertThrows(ServiceException.class, () -> facade.list(new com.sanigest.customer.dtos.query.CustomerQuery(10, 0, 20,
            "", null, null), TOKEN, customer -> customer));
        verifyNoInteractions(service);
    }
}
