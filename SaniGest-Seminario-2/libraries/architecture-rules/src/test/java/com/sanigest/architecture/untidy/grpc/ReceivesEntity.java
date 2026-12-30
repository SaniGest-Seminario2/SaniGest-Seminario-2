package com.sanigest.architecture.untidy.grpc;

import com.sanigest.architecture.untidy.entity.Sale;

public class ReceivesEntity {
    String response(Sale sale) {
        return sale.toString();
    }
}
