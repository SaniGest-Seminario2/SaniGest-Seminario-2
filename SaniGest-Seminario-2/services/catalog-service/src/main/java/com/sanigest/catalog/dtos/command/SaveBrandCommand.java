package com.sanigest.catalog.dtos.command;

/** Data of a brand, with the form already validated. */
public record SaveBrandCommand(long companyId, String name, boolean active) {

    public static final int MAX_NAME = 100;
}
