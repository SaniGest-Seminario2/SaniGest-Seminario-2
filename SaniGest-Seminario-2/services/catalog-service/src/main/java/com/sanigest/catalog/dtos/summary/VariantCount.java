package com.sanigest.catalog.dtos.summary;

import java.util.UUID;

/** How many variants an item has. */
public record VariantCount(UUID parentId, long variants) {}
