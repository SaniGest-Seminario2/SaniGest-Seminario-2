package com.sanigest.catalog.utils.facade;

import com.sanigest.authorization.client.CompanyPermissionClient;
import com.sanigest.authorization.client.CurrentUserResolver;
import com.sanigest.catalog.client.SupplierClient;
import com.sanigest.catalog.dtos.command.CreateProductCommand;
import com.sanigest.catalog.dtos.command.UpdateProductCommand;
import com.sanigest.catalog.dtos.query.ProductQuery;
import com.sanigest.catalog.dtos.result.ImportResult;
import com.sanigest.catalog.dtos.summary.ProductSummary;
import com.sanigest.catalog.dtos.view.ProductDetail;
import com.sanigest.catalog.dtos.view.ProductListRow;
import com.sanigest.catalog.entity.Product;
import com.sanigest.catalog.enums.permission.CatalogPermission;
import com.sanigest.catalog.policy.ProductPolicy;
import com.sanigest.catalog.service.ProductService;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.errors.utils.ImportRows;
import com.sanigest.paging.PageResult;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

import org.springframework.stereotype.Component;

/**
 * Orchestrates a use case: business rules, actor identity (User Service), authorization (Company Service) and main
 * supplier (Purchasing Service) <b>outside</b> the transaction, and then delegates to {@link ProductService}
 * ({@code @Transactional}).
 * <p>
 * The remote authorization is not atomic with the write: a revocation that happens between the two does not stop this
 * creation or edit. It is acceptable for the catalog (it is not a sensitive operation), same as in customers and
 * suppliers.
 */
@Component
public class ProductFacade {

    private final CurrentUserResolver currentUser;
    private final CompanyPermissionClient permissions;
    private final SupplierClient suppliers;
    private final ProductService service;

    public ProductFacade(CurrentUserResolver currentUser, CompanyPermissionClient permissions, SupplierClient suppliers,
            ProductService service) {
        this.currentUser = currentUser;
        this.permissions = permissions;
        this.suppliers = suppliers;
        this.service = service;
    }

    public ProductDetail create(CreateProductCommand command, String authorization) {
        ProductPolicy.check(command);
        var actor = currentUser.resolve(authorization);
        require(command.companyId(), CatalogPermission.PRODUCTS_CREATE, authorization);
        String supplierName = command.mainSupplierId() == null ? null
            : suppliers.requireName(command.companyId(), command.mainSupplierId(), authorization);
        return detail(service.create(command, actor.userId()), supplierName, true);
    }

    /**
     * Import: the same rules and the same permission as creation, checked once for all the rows. It does not
     * accept a main supplier: checking one per row would multiply the calls to Purchasing Service.
     */
    public ImportResult importAll(long companyId, List<CreateProductCommand> rows, boolean validateOnly,
            String authorization) {
        ImportRows.map(rows, row -> {
            if (row.mainSupplierId() != null) {
                throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "mainSupplierId: fieldNotAllowed");
            }
            ProductPolicy.check(row);
            return row;
        });
        var actor = currentUser.resolve(authorization);
        require(companyId, CatalogPermission.PRODUCTS_CREATE, authorization);
        return service.importAll(companyId, rows, actor.userId(), validateOnly);
    }

    /**
     * List: it requires {@code PRODUCTS_READ}; the cost, also {@code PRODUCTS_COST_READ} (the row says whether they can
     * see it). A single call to Company Service decides both. It does not resolve the actor with User Service:
     * {@code CheckPermissions} already evaluates the ACTIVE membership of the JWT's user and reading records no authorship.
     */
    public <T> PageResult<T> list(ProductQuery query, String authorization, Function<ProductListRow, T> mapper) {
        boolean costVisible = requireRead(query.companyId(), authorization);
        // The filter reveals which ones have a cost.
        if (query.withoutCost()) require(query.companyId(), CatalogPermission.PRODUCTS_COST_READ, authorization);
        return service.list(query, (product, variants) -> mapper.apply(new ProductListRow(product, variants, costVisible)));
    }

    public ProductSummary getSummary(long companyId, String authorization) {
        require(companyId, CatalogPermission.PRODUCTS_READ, authorization);
        return service.getSummary(companyId);
    }

    public ProductDetail get(long companyId, UUID productId, String authorization) {
        boolean costVisible = requireRead(companyId, authorization);
        var product = service.get(companyId, productId);
        return detail(product, displayName(product, authorization), costVisible);
    }

    /**
     * Edit with the same rules as creation. As in creation, the response carries the cost: whoever edits has just sent it, and every role that writes
     * items has {@code PRODUCTS_COST_READ}. The supplier is only checked if it changes: keeping the one it already had does not
     * depend on Purchasing Service being available.
     */
    public ProductDetail update(UpdateProductCommand command, String authorization) {
        ProductPolicy.check(command.values());
        long companyId = command.companyId();
        var actor = currentUser.resolve(authorization);
        require(companyId, CatalogPermission.PRODUCTS_UPDATE, authorization);
        UUID supplierId = command.values().mainSupplierId();
        if (supplierId == null) {
            return detail(service.update(command, actor.userId()), null, true);
        }
        if (!supplierId.equals(service.get(companyId, command.productId()).getMainSupplierId())) {
            String name = suppliers.requireName(companyId, supplierId, authorization);
            return detail(service.update(command, actor.userId()), name, true);
        }
        var product = service.update(command, actor.userId());
        return detail(product, displayName(product, authorization), true);
    }

    private ProductDetail detail(Product product, String supplierName, boolean costVisible) {
        return new ProductDetail(product, supplierName, service.findParentName(product), costVisible);
    }

    private String displayName(Product product, String authorization) {
        return product.getMainSupplierId() == null ? null
            : suppliers.findName(product.getCompanyId(), product.getMainSupplierId(), authorization);
    }

    /** It requires {@code PRODUCTS_READ} and returns whether they can also see the costs. */
    private boolean requireRead(long companyId, String authorization) {
        String read = CatalogPermission.PRODUCTS_READ.name();
        String cost = CatalogPermission.PRODUCTS_COST_READ.name();
        var granted = permissions.grantedPermissions(companyId, Set.of(read, cost), authorization);
        CompanyPermissionClient.require(granted, read);
        return granted.contains(cost);
    }

    private void require(long companyId, CatalogPermission permission, String authorization) {
        permissions.requirePermission(companyId, permission.name(), authorization);
    }
}
