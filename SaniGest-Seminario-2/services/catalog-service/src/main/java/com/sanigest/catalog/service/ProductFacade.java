package com.sanigest.catalog.service;

import com.sanigest.catalog.client.CompanyPermissionClient;
import com.sanigest.catalog.client.CurrentUserResolver;
import com.sanigest.catalog.client.SupplierClient;
import com.sanigest.catalog.dtos.CreateProductCommand;
import com.sanigest.catalog.dtos.PageResult;
import com.sanigest.catalog.dtos.ProductDetail;
import com.sanigest.catalog.dtos.ProductQuery;
import com.sanigest.catalog.dtos.ProductSummary;
import com.sanigest.catalog.dtos.UpdateProductCommand;
import com.sanigest.catalog.entity.Product;
import com.sanigest.catalog.enums.CatalogPermission;
import com.sanigest.catalog.policy.ProductPolicy;

import java.util.UUID;
import java.util.function.Function;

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
        return new ProductDetail(service.create(command, actor.userId()), supplierName);
    }

    /**
     * Listado: solo exige {@code PRODUCTS_READ}. No resuelve el actor con User Service: {@code CheckPermissions} ya
     * evalúa la membresía ACTIVE del usuario del JWT y la lectura no registra autoría.
     */
    public <T> PageResult<T> list(ProductQuery query, String authorization, Function<Product, T> mapper) {
        require(query.companyId(), CatalogPermission.PRODUCTS_READ, authorization);
        return service.list(query, mapper);
    }

    public ProductSummary summary(long companyId, String authorization) {
        require(companyId, CatalogPermission.PRODUCTS_READ, authorization);
        return service.summary(companyId);
    }

    public ProductDetail get(long companyId, UUID productId, String authorization) {
        require(companyId, CatalogPermission.PRODUCTS_READ, authorization);
        var product = service.get(companyId, productId);
        return new ProductDetail(product, displayName(product, authorization));
    }

    /**
     * Edición con las mismas reglas que el alta. No resuelve el actor: {@code CheckPermissions} ya evalúa su membresía y
     * el artículo solo guarda quién lo registró. El proveedor solo se comprueba si cambia: conservar el que ya tenía no
     * depende de que Purchasing Service esté disponible.
     */
    public ProductDetail update(UpdateProductCommand command, String authorization) {
        ProductPolicy.check(command.values());
        long companyId = command.companyId();
        require(companyId, CatalogPermission.PRODUCTS_UPDATE, authorization);
        UUID supplierId = command.values().mainSupplierId();
        if (supplierId == null) {
            return new ProductDetail(service.update(command), null);
        }
        if (!supplierId.equals(service.get(companyId, command.productId()).getMainSupplierId())) {
            String name = suppliers.requireName(companyId, supplierId, authorization);
            return new ProductDetail(service.update(command), name);
        }
        var product = service.update(command);
        return new ProductDetail(product, displayName(product, authorization));
    }

    private String displayName(Product product, String authorization) {
        return product.getMainSupplierId() == null ? null
            : suppliers.findName(product.getCompanyId(), product.getMainSupplierId(), authorization);
    }

    private void require(long companyId, CatalogPermission permission, String authorization) {
        permissions.requirePermission(companyId, permission.name(), authorization);
    }
}
