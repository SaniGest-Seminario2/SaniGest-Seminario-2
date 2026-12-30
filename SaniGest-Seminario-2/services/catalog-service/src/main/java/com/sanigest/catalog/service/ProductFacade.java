package com.sanigest.catalog.service;

import com.sanigest.catalog.client.CompanyPermissionClient;
import com.sanigest.catalog.client.CurrentUserResolver;
import com.sanigest.catalog.client.SupplierClient;
import com.sanigest.catalog.dtos.AdjustStockCommand;
import com.sanigest.catalog.dtos.CreateProductCommand;
import com.sanigest.catalog.dtos.ImportResult;
import com.sanigest.catalog.dtos.PageResult;
import com.sanigest.catalog.dtos.ProductDetail;
import com.sanigest.catalog.dtos.ProductQuery;
import com.sanigest.catalog.dtos.ProductSummary;
import com.sanigest.catalog.dtos.StockAdjustment;
import com.sanigest.catalog.dtos.StockMovement;
import com.sanigest.catalog.dtos.StockMovementQuery;
import com.sanigest.catalog.dtos.StockReservation;
import com.sanigest.catalog.dtos.UpdateProductCommand;
import com.sanigest.catalog.entity.Product;
import com.sanigest.catalog.enums.CatalogPermission;
import com.sanigest.catalog.policy.ProductPolicy;
import com.sanigest.catalog.policy.StockAdjustmentPolicy;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ImportRows;
import com.sanigest.errors.ServiceException;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiFunction;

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
    private final StockReservationService reservations;
    private final StockAdjustmentService adjustments;

    public ProductFacade(CurrentUserResolver currentUser, CompanyPermissionClient permissions, SupplierClient suppliers,
            ProductService service, StockReservationService reservations, StockAdjustmentService adjustments) {
        this.currentUser = currentUser;
        this.permissions = permissions;
        this.suppliers = suppliers;
        this.service = service;
        this.reservations = reservations;
        this.adjustments = adjustments;
    }

    public ProductDetail create(CreateProductCommand command, String authorization) {
        ProductPolicy.check(command);
        var actor = currentUser.resolve(authorization);
        require(command.companyId(), CatalogPermission.PRODUCTS_CREATE, authorization);
        String supplierName = command.mainSupplierId() == null ? null
            : suppliers.requireName(command.companyId(), command.mainSupplierId(), authorization);
        return new ProductDetail(service.create(command, actor.userId()), supplierName, true);
    }

    /**
     * Import: the same rules and the same permission as creation, checked once for all the rows. It does not
     * accept a main supplier: checking one per row would multiply the calls to Purchasing Service.
     */
    public ImportResult importAll(long companyId, List<CreateProductCommand> rows, boolean validateOnly,
            String authorization) {
        ImportRows.map(rows, row -> {
            if (row.mainSupplierId() != null) {
                throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "mainSupplierId: campo no permitido");
            }
            ProductPolicy.check(row);
            return row;
        });
        var actor = currentUser.resolve(authorization);
        require(companyId, CatalogPermission.PRODUCTS_CREATE, authorization);
        return service.importAll(companyId, rows, actor.userId(), validateOnly);
    }

    /**
     * List: it requires {@code PRODUCTS_READ}; the cost, also {@code PRODUCTS_COST_READ} ({@code mapper} is told whether they can
     * see it). A single call to Company Service decides both. It does not resolve the actor with User Service:
     * {@code CheckPermissions} already evaluates the ACTIVE membership of the JWT's user and reading records no authorship.
     */
    public <T> PageResult<T> list(ProductQuery query, String authorization, BiFunction<Product, Boolean, T> mapper) {
        boolean costVisible = requireRead(query.companyId(), authorization);
        return service.list(query, product -> mapper.apply(product, costVisible));
    }

    public ProductSummary summary(long companyId, String authorization) {
        require(companyId, CatalogPermission.PRODUCTS_READ, authorization);
        return service.summary(companyId);
    }

    public ProductDetail get(long companyId, UUID productId, String authorization) {
        boolean costVisible = requireRead(companyId, authorization);
        var product = service.get(companyId, productId);
        return new ProductDetail(product, displayName(product, authorization), costVisible);
    }

    /** Stock history: it only requires {@code INVENTORY_READ}. Without costs. */
    public PageResult<StockMovement> movements(StockMovementQuery query, String authorization) {
        require(query.companyId(), CatalogPermission.INVENTORY_READ, authorization);
        return service.movements(query);
    }

    /**
     * Edit with the same rules as creation. As in creation, the response carries the cost: whoever edits has just sent it, and every role that writes
     * items has {@code PRODUCTS_COST_READ}. It does not resolve the actor: {@code CheckPermissions} already evaluates their membership and the item
     * only stores who recorded it. The supplier is only checked if it changes: keeping the one it already had does not depend on Purchasing Service
     * being available.
     */
    public ProductDetail update(UpdateProductCommand command, String authorization) {
        ProductPolicy.check(command.values());
        long companyId = command.companyId();
        require(companyId, CatalogPermission.PRODUCTS_UPDATE, authorization);
        UUID supplierId = command.values().mainSupplierId();
        if (supplierId == null) {
            return new ProductDetail(service.update(command), null, true);
        }
        if (!supplierId.equals(service.get(companyId, command.productId()).getMainSupplierId())) {
            String name = suppliers.requireName(companyId, supplierId, authorization);
            return new ProductDetail(service.update(command), name, true);
        }
        var product = service.update(command);
        return new ProductDetail(product, displayName(product, authorization), true);
    }

    /** Adjustment or physical count: it requires {@code INVENTORY_MANAGE} and stores who did it. */
    public StockAdjustment adjustStock(AdjustStockCommand command, String authorization) {
        StockAdjustmentPolicy.check(command);
        var actor = currentUser.resolve(authorization);
        require(command.companyId(), CatalogPermission.INVENTORY_MANAGE, authorization);
        return adjustments.adjust(command, actor.userId());
    }

    /** @return what is available of each product that falls short; empty if it was reserved */
    public Map<UUID, BigDecimal> reserveStock(StockReservation reservation, String authorization) {
        require(reservation.companyId(), CatalogPermission.INVOICES_CREATE, authorization);
        return reservations.reserve(reservation);
    }

    public void releaseStock(long companyId, UUID reservationId, String authorization) {
        require(companyId, CatalogPermission.INVOICES_CREATE, authorization);
        reservations.release(companyId, reservationId);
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
