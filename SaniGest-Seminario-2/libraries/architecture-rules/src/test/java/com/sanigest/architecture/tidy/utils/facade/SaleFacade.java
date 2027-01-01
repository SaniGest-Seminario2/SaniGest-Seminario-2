package com.sanigest.architecture.tidy.utils.facade;

import com.sanigest.architecture.tidy.inventory.Stock;
import com.sanigest.architecture.tidy.inventory.StockLevel;

import org.springframework.transaction.support.TransactionSynchronizationManager;

public class SaleFacade {
    public StockLevel stock(Stock stock) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException();
        }
        return stock.level();
    }
}
