package com.sanigest.catalog.utils.facade;

import com.sanigest.authorization.client.CompanyPermissionClient;
import com.sanigest.catalog.dtos.command.SaveBrandCommand;
import com.sanigest.catalog.dtos.command.SaveCategoryCommand;
import com.sanigest.catalog.dtos.view.ProductBrand;
import com.sanigest.catalog.dtos.view.ProductCategory;
import com.sanigest.catalog.enums.permission.CatalogPermission;
import com.sanigest.catalog.service.BrandService;
import com.sanigest.catalog.service.CategoryService;

import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Component;

/** Authorizes what classifies the items, categories and brands, before opening the transaction. */
@Component
public class CategoryFacade {

    private final CompanyPermissionClient permissions;
    private final CategoryService categories;
    private final BrandService brands;

    public CategoryFacade(CompanyPermissionClient permissions, CategoryService categories, BrandService brands) {
        this.permissions = permissions;
        this.categories = categories;
        this.brands = brands;
    }

    public List<ProductCategory> listCategories(long companyId, String authorization) {
        require(companyId, CatalogPermission.PRODUCTS_READ, authorization);
        return categories.list(companyId);
    }

    public ProductCategory createCategory(SaveCategoryCommand values, String authorization) {
        require(values.companyId(), CatalogPermission.PRODUCTS_UPDATE, authorization);
        return categories.create(values);
    }

    public ProductCategory updateCategory(UUID id, SaveCategoryCommand values, long expectedVersion, String authorization) {
        require(values.companyId(), CatalogPermission.PRODUCTS_UPDATE, authorization);
        return categories.update(id, values, expectedVersion);
    }

    public List<ProductBrand> listBrands(long companyId, String authorization) {
        require(companyId, CatalogPermission.PRODUCTS_READ, authorization);
        return brands.list(companyId);
    }

    public ProductBrand createBrand(SaveBrandCommand values, String authorization) {
        require(values.companyId(), CatalogPermission.PRODUCTS_UPDATE, authorization);
        return brands.create(values);
    }

    public ProductBrand updateBrand(UUID id, SaveBrandCommand values, long expectedVersion, String authorization) {
        require(values.companyId(), CatalogPermission.PRODUCTS_UPDATE, authorization);
        return brands.update(id, values, expectedVersion);
    }

    private void require(long companyId, CatalogPermission permission, String authorization) {
        permissions.requirePermission(companyId, permission.name(), authorization);
    }
}
