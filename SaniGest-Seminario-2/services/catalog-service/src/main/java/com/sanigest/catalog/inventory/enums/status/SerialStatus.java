package com.sanigest.catalog.inventory.enums.status;

/** Where a serial number is. */
public enum SerialStatus {
    /** In a warehouse, or on its way to another one. */
    IN_STOCK,
    /** A customer has it. */
    SOLD,
    RETURNED_TO_SUPPLIER,
    /** An adjustment took it out: it was damaged, lost or did not appear in a count. */
    LOST
}
