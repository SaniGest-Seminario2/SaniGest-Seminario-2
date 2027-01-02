package com.sanigest.catalog.dtos.view;

import java.util.UUID;

/** Brand of the products of a company. */
public record ProductBrand(UUID id, long companyId, String name, boolean active, long version) {}
