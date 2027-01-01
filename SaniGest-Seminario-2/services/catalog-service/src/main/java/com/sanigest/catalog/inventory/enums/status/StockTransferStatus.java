package com.sanigest.catalog.inventory.enums.status;

public enum StockTransferStatus {
    /** It can still be changed. It has not touched the stock. */
    DRAFT,
    /** The goods left the source and not all of them have arrived. */
    IN_TRANSIT,
    /** Everything arrived, or it was closed with something missing. */
    RECEIVED,
    /** It was never sent. */
    CANCELLED
}
