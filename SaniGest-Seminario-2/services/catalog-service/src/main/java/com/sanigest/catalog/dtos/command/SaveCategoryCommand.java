package com.sanigest.catalog.dtos.command;

import com.sanigest.catalog.enums.type.CategoryKind;

import java.util.UUID;

/** Data of a category, with the form already validated. {@code name}: {@code null} to use the system's. */
public record SaveCategoryCommand(long companyId, String name, UUID parentId, CategoryKind kind, boolean active) {

    public static final int MAX_NAME = 100;
}
