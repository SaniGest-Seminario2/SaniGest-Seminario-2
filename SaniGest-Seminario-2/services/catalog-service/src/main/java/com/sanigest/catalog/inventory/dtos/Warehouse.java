package com.sanigest.catalog.inventory.dtos;

import java.util.UUID;

/** @param name {@code null}: the system one, which each user sees in their language */
public record Warehouse(UUID id, long companyId, String code, String name, String address, boolean active,
        boolean isDefault, long version) {}
