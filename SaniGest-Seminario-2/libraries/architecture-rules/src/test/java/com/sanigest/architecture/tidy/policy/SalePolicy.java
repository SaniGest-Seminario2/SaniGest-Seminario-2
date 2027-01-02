package com.sanigest.architecture.tidy.policy;

import com.sanigest.architecture.tidy.entity.Sale;

public class SalePolicy {
    public boolean allows(Sale sale) {
        return sale != null;
    }
}
