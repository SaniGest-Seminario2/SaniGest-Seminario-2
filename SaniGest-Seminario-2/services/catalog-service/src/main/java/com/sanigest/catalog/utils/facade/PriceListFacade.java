package com.sanigest.catalog.utils.facade;

import com.sanigest.authorization.client.CompanyPermissionClient;
import com.sanigest.catalog.dtos.command.ImportPriceCommand;
import com.sanigest.catalog.dtos.command.SavePriceListCommand;
import com.sanigest.catalog.dtos.query.PriceQuery;
import com.sanigest.catalog.dtos.result.ImportResult;
import com.sanigest.catalog.dtos.view.ListPrice;
import com.sanigest.catalog.dtos.view.PriceList;
import com.sanigest.catalog.enums.permission.CatalogPermission;
import com.sanigest.catalog.service.PriceListService;

import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Component;

/** Authorizes the operations on price lists before opening the transaction. */
@Component
public class PriceListFacade {

    private final CompanyPermissionClient permissions;
    private final PriceListService service;

    public PriceListFacade(CompanyPermissionClient permissions, PriceListService service) {
        this.permissions = permissions;
        this.service = service;
    }

    /** @param customerId only the one of this customer; {@code null}: all of them */
    public List<PriceList> list(long companyId, UUID customerId, String authorization) {
        require(companyId, CatalogPermission.PRODUCTS_READ, authorization);
        return customerId == null ? service.list(companyId) : service.findOfCustomer(companyId, customerId).stream().toList();
    }

    public PriceList get(long companyId, UUID id, String authorization) {
        require(companyId, CatalogPermission.PRODUCTS_READ, authorization);
        return service.get(companyId, id);
    }

    public PriceList create(SavePriceListCommand values, String authorization) {
        require(values.companyId(), CatalogPermission.PRODUCTS_UPDATE, authorization);
        return service.create(values);
    }

    public PriceList update(UUID id, SavePriceListCommand values, long expectedVersion, String authorization) {
        require(values.companyId(), CatalogPermission.PRODUCTS_UPDATE, authorization);
        return service.update(id, values, expectedVersion);
    }

    public ImportResult importItems(long companyId, UUID id, List<ImportPriceCommand> rows, boolean validateOnly, String authorization) {
        require(companyId, CatalogPermission.PRODUCTS_UPDATE, authorization);
        return service.importItems(companyId, id, rows, validateOnly);
    }

    public void assign(long companyId, UUID customerId, UUID listId, String authorization) {
        require(companyId, CatalogPermission.PRODUCTS_UPDATE, authorization);
        service.assign(companyId, customerId, listId);
    }

    public List<ListPrice> resolve(PriceQuery query, String authorization) {
        require(query.companyId(), CatalogPermission.PRODUCTS_READ, authorization);
        return service.resolve(query);
    }

    private void require(long companyId, CatalogPermission permission, String authorization) {
        permissions.requirePermission(companyId, permission.name(), authorization);
    }
}
