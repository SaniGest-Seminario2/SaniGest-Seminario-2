package com.sanigest.gateway.dtos.catalog;

/** Brand of the company's items. */
public record ProductBrandBody(
    String id,
    long companyId,
    String name,
    boolean active,
    long version
) {}
