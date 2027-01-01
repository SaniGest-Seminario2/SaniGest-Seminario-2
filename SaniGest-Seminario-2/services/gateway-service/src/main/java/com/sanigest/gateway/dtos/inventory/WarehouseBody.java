package com.sanigest.gateway.dtos.inventory;

import org.jspecify.annotations.Nullable;

/** @param name {@code null}: the one the system created, "Almacén principal", in the user's language */
public record WarehouseBody(
    String id,
    long companyId,
    String code,
    @Nullable String name,
    @Nullable String address,
    boolean active,
    boolean isDefault,
    long version
) {}
