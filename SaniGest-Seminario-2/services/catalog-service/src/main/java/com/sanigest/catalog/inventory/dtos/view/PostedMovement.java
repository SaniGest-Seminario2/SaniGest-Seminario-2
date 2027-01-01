package com.sanigest.catalog.inventory.dtos.view;

import com.sanigest.catalog.inventory.utils.calculator.InventoryValue;

/** Movement already in the history, with what it did to the value. */
public record PostedMovement(long id, StockEntry entry, InventoryValue.Change change) {}
