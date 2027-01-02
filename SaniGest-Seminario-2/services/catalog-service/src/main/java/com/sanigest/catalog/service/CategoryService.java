package com.sanigest.catalog.service;

import com.sanigest.catalog.dtos.command.SaveCategoryCommand;
import com.sanigest.catalog.dtos.view.ProductCategory;
import com.sanigest.catalog.enums.type.ProductType;
import com.sanigest.catalog.exceptions.CategoryErrors;
import com.sanigest.catalog.policy.CategoryPolicy;
import com.sanigest.catalog.repository.CategoryRepository;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.validation.utils.text.TextNormalizer;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Categories and subcategories of a company's products and services. */
@Service
public class CategoryService {

    private static final Comparator<ProductCategory> BY_NAME =
        Comparator.comparing(category -> category.searchNames().getFirst());

    private final CategoryRepository categories;

    public CategoryService(CategoryRepository categories) {
        this.categories = categories;
    }

    /** By name, each one followed by its subcategories. */
    @Transactional
    public List<ProductCategory> list(long companyId) {
        categories.ensureSystemCategories(companyId);
        var all = categories.list(companyId);
        var result = new ArrayList<ProductCategory>();
        all.stream().filter(category -> category.parentId() == null).sorted(BY_NAME).forEach(parent -> {
            result.add(parent);
            all.stream().filter(category -> parent.id().equals(category.parentId())).sorted(BY_NAME).forEach(result::add);
        });
        return result;
    }

    /** Those whose name contains the text in any language, with their subcategories. */
    @Transactional(readOnly = true)
    public Set<UUID> findMatching(long companyId, String text) {
        String searched = TextNormalizer.fold(text);
        var all = categories.list(companyId);
        var found = all.stream().filter(category -> category.searchNames().stream().anyMatch(name -> name.contains(searched)))
            .map(ProductCategory::id).collect(Collectors.toSet());
        all.stream().filter(category -> found.contains(category.parentId())).map(ProductCategory::id).toList()
            .forEach(found::add);
        return found;
    }

    /**
     * The category of an item about to be saved. It must run in its transaction: until it ends, the category does not change.
     *
     * @param currentId the one the item already has, which can be inactive; {@code null} on creation
     * @throws ServiceException INVALID_ARGUMENT in {@code categoryId}
     */
    @Transactional
    public ProductCategory resolve(long companyId, UUID categoryId, ProductType type, UUID currentId) {
        categories.ensureSystemCategories(companyId);
        var category = categories.findForShare(companyId, categoryId).orElseThrow(() -> rejected(CategoryErrors.NOT_FOUND));
        if (!category.active() && !Objects.equals(categoryId, currentId)) throw rejected(CategoryErrors.INACTIVE);
        if (!category.kind().accepts(type)) throw rejected(CategoryErrors.TYPE_MISMATCH);
        return category;
    }

    /** {@code null} without one. */
    @Transactional(readOnly = true)
    public ProductCategory find(long companyId, UUID id) {
        return id == null ? null : categories.find(companyId, id).orElse(null);
    }

    @Transactional
    public ProductCategory create(SaveCategoryCommand values) {
        categories.ensureSystemCategories(values.companyId());
        CategoryPolicy.check(categories.lockAll(values.companyId()), null, values, false);
        UUID id = UUID.randomUUID();
        categories.insert(id, values);
        return categories.findForShare(values.companyId(), id).orElseThrow();
    }

    /** Deactivating one also deactivates its subcategories; activating it again does not bring them back. */
    @Transactional
    public ProductCategory update(UUID id, SaveCategoryCommand values, long expectedVersion) {
        var all = categories.lockAll(values.companyId());
        var current = all.stream().filter(category -> category.id().equals(id)).findFirst()
            .orElseThrow(CategoryErrors::notFound);
        if (current.version() != expectedVersion) throw CategoryErrors.versionConflict();
        CategoryPolicy.check(all, current, values, categories.hasItemsOutside(values.companyId(), id, values.kind()));
        categories.update(id, values);
        if (!values.active()) categories.deactivateChildren(values.companyId(), id);
        return categories.findForShare(values.companyId(), id).orElseThrow();
    }

    private static ServiceException rejected(String error) {
        return new ServiceException(ErrorCode.INVALID_ARGUMENT, "categoryId: " + error);
    }
}
