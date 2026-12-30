package com.sanigest.architecture.tidy.inventory.service;

import com.sanigest.architecture.tidy.inventory.Stock;
import com.sanigest.architecture.tidy.inventory.StockLevel;

public class StockService implements Stock {
    @Override
    public StockLevel level() {
        return new StockLevel(0);
    }
}
