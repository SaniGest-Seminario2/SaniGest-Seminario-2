package com.sanigest.gateway.dtos.catalog;

import java.util.List;

/** What tells the variants of an item apart. On the parent, with every value it can take; on a variant, with its own one. */
public record ProductAttributeBody(String name, List<String> values) {}
