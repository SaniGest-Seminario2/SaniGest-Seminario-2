package com.sanigest.catalog.inventory.service;

import com.sanigest.catalog.client.CompanyPermissionClient;
import com.sanigest.catalog.client.CurrentUserResolver;
import com.sanigest.catalog.dtos.PageResult;
import com.sanigest.catalog.enums.CatalogPermission;
import com.sanigest.catalog.inventory.dtos.SaveStockTransferCommand;
import com.sanigest.catalog.inventory.dtos.StockTransfer;
import com.sanigest.catalog.inventory.dtos.StockTransferAction;
import com.sanigest.catalog.inventory.dtos.StockTransferQuery;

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

    public PageResult<StockTransfer> page(StockTransferQuery query, String authorization) {
        permissions.requirePermission(query.companyId(), CatalogPermission.INVENTORY_READ.name(), authorization);
        return transfers.page(query);
    }

    public StockTransfer get(long companyId, UUID id, String authorization) {
        permissions.requirePermission(companyId, CatalogPermission.INVENTORY_READ.name(), authorization);
        return transfers.get(companyId, id);
    }

    public StockTransfer create(SaveStockTransferCommand values, UUID idempotencyKey, String authorization) {
        UUID actorId = manager(values.companyId(), authorization);
        return transfers.create(values, idempotencyKey, actorId);
    }

    public StockTransfer update(UUID id, SaveStockTransferCommand values, long expectedVersion, String authorization) {
        manager(values.companyId(), authorization);
        return transfers.update(id, values, expectedVersion);
    }

    public StockTransfer send(StockTransferAction action, String authorization) {
        return transfers.send(action, manager(action.companyId(), authorization));
    }

    public StockTransfer receive(StockTransferAction action, List<SaveStockTransferCommand.Line> arrived, String authorization) {
        return transfers.receive(action, arrived, manager(action.companyId(), authorization));
    }

    public StockTransfer close(StockTransferAction action, String reason, String authorization) {
        return transfers.close(action, reason, manager(action.companyId(), authorization));
    }

    public StockTransfer cancel(StockTransferAction action, String authorization) {
        return transfers.cancel(action, manager(action.companyId(), authorization));
    }

    /** @return who it is, once it is known that they can manage the inventory */
    private UUID manager(long companyId, String authorization) {
        permissions.requirePermission(companyId, CatalogPermission.INVENTORY_MANAGE.name(), authorization);
        return currentUser.resolve(authorization).userId();
    }
}
