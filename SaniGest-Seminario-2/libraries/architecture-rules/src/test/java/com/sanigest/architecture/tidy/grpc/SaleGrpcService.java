package com.sanigest.architecture.tidy.grpc;

import com.sanigest.architecture.tidy.entity.Sale;

import java.util.stream.Stream;

public class SaleGrpcService {
    public String get() {
        return Stream.of(new Sale()).map(sale -> sale.toString()).findFirst().orElseThrow();
    }
}
