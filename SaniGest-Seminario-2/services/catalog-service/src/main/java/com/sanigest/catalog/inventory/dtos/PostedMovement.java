package com.sanigest.catalog.inventory.dtos;

import com.sanigest.catalog.inventory.policy.InventoryValue;

/** Movement already in the history, with what it did to the value. */
public record PostedMovement(long id, StockEntry entry, InventoryValue.Change change) {}
