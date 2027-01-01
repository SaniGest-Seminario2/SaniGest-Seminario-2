package com.sanigest.catalog.inventory.dtos.command;

/** Data of a warehouse, with the form already validated. {@code name} and {@code address} are {@code null} if empty. */
public record SaveWarehouseCommand(long companyId, String code, String name, String address, boolean active,
        boolean isDefault) {

    public static final int MAX_CODE = 20;
    public static final int MAX_NAME = 100;
    public static final int MAX_ADDRESS = 250;
}
