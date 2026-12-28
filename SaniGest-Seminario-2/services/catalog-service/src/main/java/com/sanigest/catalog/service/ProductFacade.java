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
 * Orquesta un caso de uso: reglas de negocio, identidad del actor (User Service), autorización (Company Service) y
 * proveedor principal (Purchasing Service) <b>fuera</b> de la transacción, y después delega en {@link ProductService}
 * ({@code @Transactional}).
 * <p>
 * La autorización remota no es atómica con la escritura: una revocación que ocurra entre ambas no detiene esta alta o
 * edición. Es aceptable para el catálogo (no es una operación sensible), igual que en clientes y proveedores.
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
     * Importación: las mismas reglas y el mismo permiso que el alta, comprobados una vez para todas las filas. No
     * admite proveedor principal: comprobar uno por fila multiplicaría las llamadas a Purchasing Service.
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
     * Listado: exige {@code PRODUCTS_READ}; el costo, además, {@code PRODUCTS_COST_READ} ({@code mapper} recibe si puede
     * verlo). Una sola llamada a Company Service decide ambos. No resuelve el actor con User Service: {@code CheckPermissions} ya
     * evalúa la membresía ACTIVE del usuario del JWT y la lectura no registra autoría.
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

    /** Historial de existencias: solo exige {@code INVENTORY_READ}. Sin costos. */
    public PageResult<StockMovement> movements(StockMovementQuery query, String authorization) {
        require(query.companyId(), CatalogPermission.INVENTORY_READ, authorization);
        return service.movements(query);
    }

    /**
     * Edición con las mismas reglas que el alta. Como en el alta, la respuesta lleva el costo: lo acaba de enviar quien
     * edita, y todo rol que escribe artículos tiene {@code PRODUCTS_COST_READ}. No resuelve el actor: {@code CheckPermissions} ya evalúa su membresía y
     * el artículo solo guarda quién lo registró. El proveedor solo se comprueba si cambia: conservar el que ya tenía no
     * depende de que Purchasing Service esté disponible.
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

    /** Ajuste o conteo físico: exige {@code INVENTORY_MANAGE} y guarda quién lo hizo. */
    public StockAdjustment adjustStock(AdjustStockCommand command, String authorization) {
        StockAdjustmentPolicy.check(command);
        var actor = currentUser.resolve(authorization);
        require(command.companyId(), CatalogPermission.INVENTORY_MANAGE, authorization);
        return adjustments.adjust(command, actor.userId());
    }

    /** @return lo disponible de cada producto que no alcanza; vacío si quedó reservado */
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

    /** Exige {@code PRODUCTS_READ} y devuelve si además puede ver los costos. */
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
