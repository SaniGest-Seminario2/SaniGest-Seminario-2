package com.sanigest.catalog.dtos.view;

import java.util.List;

/** A property that tells variants apart. On the parent, with every value it can take; on a variant, with its own one. */
public record ProductAttribute(String name, List<String> values) {

    public ProductAttribute {
        values = List.copyOf(values);
    }
}
