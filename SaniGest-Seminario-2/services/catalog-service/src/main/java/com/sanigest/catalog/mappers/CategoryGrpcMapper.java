package com.sanigest.catalog.mappers;

import static com.sanigest.catalog.mappers.ContractValues.REQUIRED;
import static com.sanigest.catalog.mappers.ContractValues.orEmpty;
import static com.sanigest.catalog.mappers.ContractValues.parseUuid;
import static com.sanigest.catalog.mappers.ContractValues.toDomain;
import static com.sanigest.validation.utils.text.TextNormalizer.blankToNull;

import com.sanigest.catalog.dtos.command.SaveBrandCommand;
import com.sanigest.catalog.dtos.command.SaveCategoryCommand;
import com.sanigest.catalog.dtos.view.ProductBrand;
import com.sanigest.catalog.dtos.view.ProductCategory;
import com.sanigest.catalog.enums.type.CategoryKind;
import com.sanigest.catalog.exceptions.BrandErrors;
import com.sanigest.catalog.exceptions.CategoryErrors;
import com.sanigest.contract.catalog.v1.CreateProductBrandRequest;
import com.sanigest.contract.catalog.v1.CreateProductCategoryRequest;
import com.sanigest.contract.catalog.v1.ListProductBrandsResponse;
import com.sanigest.contract.catalog.v1.ListProductCategoriesResponse;
import com.sanigest.contract.catalog.v1.ProductBrandResponse;
import com.sanigest.contract.catalog.v1.ProductCategoryResponse;
import com.sanigest.contract.catalog.v1.UpdateProductBrandRequest;
import com.sanigest.contract.catalog.v1.UpdateProductCategoryRequest;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.CommonErrors;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.validation.ValidationErrors;

import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Component;

/** Translates the categories and brands between the gRPC contract and the domain, and validates their form. */
@Component
public class CategoryGrpcMapper {

    private static final String KIND = "CATEGORY_KIND_";

    /** @throws ServiceException INVALID_ARGUMENT with {@code campo: mensaje; ...} */
    public SaveCategoryCommand toCommand(CreateProductCategoryRequest request) {
        return toCategory(request.getCompanyId(), request.getName(), request.getParentId(), request.getKind(), true);
    }

    /** @throws ServiceException INVALID_ARGUMENT with {@code campo: mensaje; ...} */
    public SaveCategoryCommand toCommand(UpdateProductCategoryRequest request) {
        return toCategory(request.getCompanyId(), request.getName(), request.getParentId(), request.getKind(),
            request.getActive());
    }

    /** That the name is not missing is checked by {@code CategoryPolicy}: a system category can go without one. */
    private static SaveCategoryCommand toCategory(long companyId, String name, String parentId,
            com.sanigest.contract.catalog.v1.CategoryKind kind, boolean active) {
        var errors = new ValidationErrors();
        UUID parent = parentId.isBlank() ? null : parseUuid(parentId.strip());
        if (parent == null && !parentId.isBlank()) errors.reject("parentId", CategoryErrors.NOT_FOUND);
        var values = new SaveCategoryCommand(requireCompanyId(companyId), blankToNull(name), parent,
            toDomain(CategoryKind.class, kind, KIND, null, "kind", errors), active);
        if (kind == com.sanigest.contract.catalog.v1.CategoryKind.CATEGORY_KIND_UNSPECIFIED) errors.reject("kind", REQUIRED);
        rejectLongName(values.name(), SaveCategoryCommand.MAX_NAME, errors);
        throwIfAny(errors);
        return values;
    }

    /** @throws ServiceException INVALID_ARGUMENT with {@code campo: mensaje; ...} */
    public SaveBrandCommand toCommand(CreateProductBrandRequest request) {
        return toBrand(request.getCompanyId(), request.getName(), true);
    }

    /** @throws ServiceException INVALID_ARGUMENT with {@code campo: mensaje; ...} */
    public SaveBrandCommand toCommand(UpdateProductBrandRequest request) {
        return toBrand(request.getCompanyId(), request.getName(), request.getActive());
    }

    private static SaveBrandCommand toBrand(long companyId, String name, boolean active) {
        var errors = new ValidationErrors();
        var values = new SaveBrandCommand(requireCompanyId(companyId), blankToNull(name), active);
        if (values.name() == null) errors.reject("name", REQUIRED);
        rejectLongName(values.name(), SaveBrandCommand.MAX_NAME, errors);
        throwIfAny(errors);
        return values;
    }

    /** An id that is not a UUID does not identify any category: NOT_FOUND, like any other nonexistent one. */
    public UUID toCategoryId(UpdateProductCategoryRequest request) {
        UUID id = parseUuid(request.getCategoryId());
        if (id == null) throw CategoryErrors.notFound();
        return id;
    }

    /** The same as {@link #toCategoryId}. */
    public UUID toBrandId(UpdateProductBrandRequest request) {
        UUID id = parseUuid(request.getBrandId());
        if (id == null) throw BrandErrors.notFound();
        return id;
    }

    public ListProductCategoriesResponse toCategoriesResponse(List<ProductCategory> categories) {
        return ListProductCategoriesResponse.newBuilder().addAllCategories(categories.stream().map(this::toResponse).toList())
            .build();
    }

    public ProductCategoryResponse toResponse(ProductCategory category) {
        return ProductCategoryResponse.newBuilder().setId(category.id().toString()).setCompanyId(category.companyId())
            .setSystemCode(category.systemCode() == null ? "" : category.systemCode().name())
            .setName(orEmpty(category.name()))
            .setParentId(category.parentId() == null ? "" : category.parentId().toString())
            .setKind(com.sanigest.contract.catalog.v1.CategoryKind.valueOf(KIND + category.kind().name()))
            .setActive(category.active()).setVersion(category.version()).build();
    }

    public ListProductBrandsResponse toBrandsResponse(List<ProductBrand> brands) {
        return ListProductBrandsResponse.newBuilder().addAllBrands(brands.stream().map(this::toResponse).toList()).build();
    }

    public ProductBrandResponse toResponse(ProductBrand brand) {
        return ProductBrandResponse.newBuilder().setId(brand.id().toString()).setCompanyId(brand.companyId())
            .setName(brand.name()).setActive(brand.active()).setVersion(brand.version()).build();
    }

    private static long requireCompanyId(long value) {
        if (value <= 0) throw CommonErrors.invalidCompanyId();
        return value;
    }

    private static void rejectLongName(String name, int max, ValidationErrors errors) {
        if (name != null && name.length() > max) errors.reject("name", "maxCharactersExceeded(max=" + max + ")");
    }

    private static void throwIfAny(ValidationErrors errors) {
        if (errors.hasErrors()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
        }
    }
}
