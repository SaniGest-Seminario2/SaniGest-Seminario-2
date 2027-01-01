package com.sanigest.catalog.policy;

import com.sanigest.catalog.dtos.command.SaveCategoryCommand;
import com.sanigest.catalog.dtos.view.ProductCategory;
import com.sanigest.catalog.exceptions.CategoryErrors;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.validation.ValidationErrors;
import com.sanigest.validation.utils.text.TextNormalizer;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Rules of a company's tree of categories: two levels, one name per parent (also in the other language, for the system's
 * names) and a subcategory that fits in its parent.
 */
public final class CategoryPolicy {

    static final String REQUIRED = "required";
    static final String PARENT_IS_SUBCATEGORY = "categoryParentIsSubcategory";
    static final String HAS_SUBCATEGORIES = "categoryHasSubcategories";
    static final String PARENT_INACTIVE = "categoryParentInactive";
    static final String PARENT_KIND = "categoryParentKind";
    static final String KIND_IN_USE = "categoryKindInUse";

    private CategoryPolicy() {}

    /**
     * @param all      the company's categories
     * @param current  the one being edited; {@code null} on creation
     * @param excludes it has items that {@code values.kind()} does not accept
     * @throws ServiceException INVALID_ARGUMENT with {@code campo: mensaje; ...}
     */
    public static void check(List<ProductCategory> all, ProductCategory current, SaveCategoryCommand values, boolean excludes) {
        var errors = new ValidationErrors();
        UUID id = current == null ? null : current.id();
        var children = all.stream().filter(category -> id != null && id.equals(category.parentId())).toList();
        checkParent(all, id, values, !children.isEmpty(), errors);
        if (excludes || children.stream().anyMatch(child -> !values.kind().contains(child.kind()))) {
            errors.reject("kind", KIND_IN_USE);
        }
        if (values.name() == null && (current == null || current.systemCode() == null)) {
            errors.reject("name", REQUIRED);
        } else if (all.stream().filter(other -> !other.id().equals(id) && Objects.equals(other.parentId(), values.parentId()))
                .anyMatch(sibling -> sibling.searchNames().stream().anyMatch(namesOf(current, values)::contains))) {
            errors.reject("name", CategoryErrors.DUPLICATE_NAME);
        }
        if (errors.hasErrors()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
        }
    }

    private static void checkParent(List<ProductCategory> all, UUID id, SaveCategoryCommand values, boolean hasChildren,
            ValidationErrors errors) {
        if (values.parentId() == null) return;
        var parent = all.stream().filter(category -> category.id().equals(values.parentId())).findFirst().orElse(null);
        if (parent == null) errors.reject("parentId", CategoryErrors.NOT_FOUND);
        else if (parent.parentId() != null || parent.id().equals(id)) errors.reject("parentId", PARENT_IS_SUBCATEGORY);
        else if (hasChildren) errors.reject("parentId", HAS_SUBCATEGORIES);
        else if (values.active() && !parent.active()) errors.reject("parentId", PARENT_INACTIVE);
        else if (!parent.kind().contains(values.kind())) errors.reject("kind", PARENT_KIND);
    }

    private static List<String> namesOf(ProductCategory current, SaveCategoryCommand values) {
        return values.name() != null ? List.of(TextNormalizer.fold(values.name()))
            : current.systemCode().names().stream().map(TextNormalizer::fold).toList();
    }
}
