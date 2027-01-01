package com.sanigest.purchasing.grpc;

import com.sanigest.contract.purchasing.v1.CheckProductUsageRequest;
import com.sanigest.contract.purchasing.v1.ProductUsageResponse;
import com.sanigest.contract.purchasing.v1.ProductUsageServiceGrpc;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.CommonErrors;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.errors.grpc.GrpcUnaryHandler;
import com.sanigest.purchasing.utils.facade.ProductUsageFacade;
import com.sanigest.security.grpc.GrpcSecurityContext;

import io.grpc.stub.StreamObserver;

import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Answers Catalog Service with the JWT of whoever is changing the item. */
@Component
public class ProductUsageGrpcService extends ProductUsageServiceGrpc.ProductUsageServiceImplBase {

    private static final Logger log = LoggerFactory.getLogger(ProductUsageGrpcService.class);

    private final ProductUsageFacade usage;

    public ProductUsageGrpcService(ProductUsageFacade usage) {
        this.usage = usage;
    }

    @Override
    public void checkProductUsage(CheckProductUsageRequest request, StreamObserver<ProductUsageResponse> observer) {
        GrpcUnaryHandler.unary(log, "CheckProductUsage", observer, () -> {
            if (request.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
            return ProductUsageResponse.newBuilder().setInUse(usage.isInUse(request.getCompanyId(), parseId(request.getProductId()),
                "Bearer " + GrpcSecurityContext.getJwt().getTokenValue())).build();
        });
    }

    private static UUID parseId(String value) {
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException exception) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "productId: productNotFound");
        }
    }
}
