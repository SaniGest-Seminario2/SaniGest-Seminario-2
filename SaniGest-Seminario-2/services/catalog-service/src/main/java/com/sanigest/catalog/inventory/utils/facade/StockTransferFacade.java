package com.sanigest.catalog.inventory.utils.facade;

import com.sanigest.authorization.client.CompanyPermissionClient;
import com.sanigest.authorization.client.CurrentUserResolver;
import com.sanigest.catalog.enums.permission.CatalogPermission;
import com.sanigest.catalog.inventory.dtos.command.SaveStockTransferCommand;
import com.sanigest.catalog.inventory.dtos.query.StockTransferQuery;
import com.sanigest.catalog.inventory.dtos.view.StockTransfer;
import com.sanigest.catalog.inventory.dtos.view.StockTransferAction;
import com.sanigest.catalog.inventory.service.StockTransferService;
import com.sanigest.paging.PageResult;

import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Component;

/** Identity and authorization of the transfers, <b>outside</b> the transaction, as in {@link InventoryFacade}. */
@Component
public class StockTransferFacade {

    private final CurrentUserResolver currentUser;
    private final CompanyPermissionClient permissions;
    private final StockTransferService transfers;

    public StockTransferFacade(CurrentUserResolver currentUser, CompanyPermissionClient permissions, StockTransferService transfers) {
        this.currentUser = currentUser;
        this.permissions = permissions;
        this.transfers = transfers;
    }

    public PageResult<StockTransfer> listTransfers(StockTransferQuery query, String authorization) {
        permissions.requirePermission(query.companyId(), CatalogPermission.INVENTORY_READ.name(), authorization);
        return transfers.listTransfers(query);
    }

    public StockTransfer get(long companyId, UUID id, String authorization) {
        permissions.requirePermission(companyId, CatalogPermission.INVENTORY_READ.name(), authorization);
        return transfers.get(companyId, id);
    }

    public StockTransfer create(SaveStockTransferCommand values, UUID idempotencyKey, String authorization) {
        UUID actorId = requireManager(values.companyId(), authorization);
        return transfers.create(values, idempotencyKey, actorId);
    }

    public StockTransfer update(UUID id, SaveStockTransferCommand values, long expectedVersion, String authorization) {
        UUID actorId = requireManager(values.companyId(), authorization);
        return transfers.update(id, values, expectedVersion, actorId);
    }

    public StockTransfer send(StockTransferAction action, String authorization) {
        return transfers.send(action, requireManager(action.companyId(), authorization));
    }

    public StockTransfer receive(StockTransferAction action, List<SaveStockTransferCommand.Line> arrived, String authorization) {
        return transfers.receive(action, arrived, requireManager(action.companyId(), authorization));
    }

    public StockTransfer close(StockTransferAction action, String reason, String authorization) {
        return transfers.close(action, reason, requireManager(action.companyId(), authorization));
    }

    public StockTransfer cancel(StockTransferAction action, String authorization) {
        return transfers.cancel(action, requireManager(action.companyId(), authorization));
    }

    /** @return who it is, once it is known that they can manage the inventory */
    private UUID requireManager(long companyId, String authorization) {
        permissions.requirePermission(companyId, CatalogPermission.INVENTORY_MANAGE.name(), authorization);
        return currentUser.resolve(authorization).userId();
    }
}
