package com.sanigest.catalog.inventory.utils.facade;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.sanigest.authorization.client.CompanyPermissionClient;
import com.sanigest.authorization.client.CurrentUserResolver;
import com.sanigest.authorization.dtos.CurrentUserIdentity;
import com.sanigest.catalog.inventory.dtos.command.SaveStockTransferCommand;
import com.sanigest.catalog.inventory.dtos.query.StockTransferQuery;
import com.sanigest.catalog.inventory.dtos.view.StockTransferAction;
import com.sanigest.catalog.inventory.service.StockTransferService;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

class StockTransferFacadeTest {

    private static final String TOKEN = "Bearer t";
    private static final UUID ID = UUID.fromString("7d0c1c46-2a53-4f0e-8a39-6a2b7d1f9e10");
    private static final StockTransferAction ACTION = new StockTransferAction(10, ID, ID, 1);
    private static final SaveStockTransferCommand VALUES = new SaveStockTransferCommand(10, ID, ID, null, List.of());

    private final CurrentUserResolver users = mock(CurrentUserResolver.class);
    private final CompanyPermissionClient permissions = mock(CompanyPermissionClient.class);
    private final StockTransferService transfers = mock(StockTransferService.class);
    private final StockTransferFacade facade = new StockTransferFacade(users, permissions, transfers);

    @Test
    void readingRequiresInventoryRead() {
        denied("INVENTORY_READ", List.of(() -> facade.listTransfers(new StockTransferQuery(10, null, 0, 20), TOKEN),
            () -> facade.get(10, ID, TOKEN)));
    }

    @Test
    void everyWriteRequiresInventoryManage() {
        denied("INVENTORY_MANAGE", List.of(() -> facade.create(VALUES, ID, TOKEN), () -> facade.update(ID, VALUES, 0, TOKEN),
            () -> facade.send(ACTION, TOKEN), () -> facade.receive(ACTION, List.of(), TOKEN), () -> facade.close(ACTION, "x", TOKEN),
            () -> facade.cancel(ACTION, TOKEN)));
    }

    @Test
    void itKeepsWhoDidIt() {
        when(users.resolve(TOKEN)).thenReturn(new CurrentUserIdentity(ID, "Ana"));
        facade.send(ACTION, TOKEN);
        verify(transfers).send(ACTION, ID);
    }

    private void denied(String permission, List<Executable> attempts) {
        doThrow(new ServiceException(ErrorCode.PERMISSION_DENIED, "no")).when(permissions).requirePermission(anyLong(), eq(permission), eq(TOKEN));
        attempts.forEach(attempt -> assertThrows(ServiceException.class, attempt));
        verifyNoInteractions(transfers);
    }
}
