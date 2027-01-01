package com.sanigest.catalog.enums.type;

/** How the units of a product that tracks stock are told apart. */
public enum ProductTracking {
    /** They are all the same. */
    NONE,
    /** By lot, each one with its expiry date. */
    LOT,
    /** One by one, each with its serial number. */
    SERIAL
}
