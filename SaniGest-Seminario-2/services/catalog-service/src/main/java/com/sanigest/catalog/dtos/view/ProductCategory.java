package com.sanigest.catalog.dtos.view;

import com.sanigest.catalog.enums.category.SystemCategory;
import com.sanigest.catalog.enums.type.CategoryKind;
import com.sanigest.validation.utils.text.TextNormalizer;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * Category of a company.
 *
 * @param systemCode {@code null} if the company created it
 * @param name       {@code null}: that of the system, in the language of each user
 * @param parentId   {@code null} in a main one
 */
public record ProductCategory(UUID id, long companyId, SystemCategory systemCode, String name, UUID parentId,
        CategoryKind kind, boolean active, long version) {

    /** What it is called, ready to compare: a single name or, if it is the system's, one in each language. */
    public List<String> searchNames() {
        Collection<String> names = name == null ? systemCode.names() : List.of(name);
        return names.stream().map(TextNormalizer::fold).distinct().toList();
    }

    /** Its name or, if it is the system's, its code. */
    public String nameOrCode() {
        return name == null ? systemCode.name() : name;
    }
}
