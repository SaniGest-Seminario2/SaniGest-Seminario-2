package com.sanigest.catalog.enums.filter;

/** Which items a list returns when there are variants. */
public enum VariantFilter {
    ALL,
    /** Without the parents: what can be sold, bought or stocked. */
    SELLABLE,
    /** Each parent stands for its variants, except those that match by something of their own, like the SKU or the stock. */
    GROUPED
}
