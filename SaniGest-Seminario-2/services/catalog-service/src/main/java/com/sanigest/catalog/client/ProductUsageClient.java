package com.sanigest.catalog.client;

import com.sanigest.errors.exceptions.RemoteErrors;
import com.sanigest.errors.exceptions.ServiceException;

import io.grpc.StatusRuntimeException;

import java.util.Objects;
import java.util.UUID;

import org.springframework.stereotype.Component;

/**
 * Whether a sale or a purchase mentions an item: the documents live in Billing and Purchasing Service. It is asked with the user's
 * JWT. Remote call with a deadline: call it outside the transaction. Fail-closed: if it cannot be checked, the change is not made.
 */
@Component
public class ProductUsageClient {

    private final com.sanigest.grpc.billing.ProductUsageServiceClient sales;
    private final com.sanigest.grpc.purchasing.ProductUsageServiceClient purchases;

    public ProductUsageClient(com.sanigest.grpc.billing.ProductUsageServiceClient sales,
            com.sanigest.grpc.purchasing.ProductUsageServiceClient purchases) {
        this.sales = Objects.requireNonNull(sales, "sales");
        this.purchases = Objects.requireNonNull(purchases, "purchases");
    }

    /** @throws ServiceException if either service denies, does not answer or fails */
    public boolean isInUse(long companyId, UUID productId, String authorization) {
        try {
            return sales.isInUse(com.sanigest.contract.billing.v1.CheckProductUsageRequest.newBuilder()
                    .setCompanyId(companyId).setProductId(productId.toString()).build(), authorization)
                || purchases.isInUse(com.sanigest.contract.purchasing.v1.CheckProductUsageRequest.newBuilder()
                    .setCompanyId(companyId).setProductId(productId.toString()).build(), authorization);
        } catch (StatusRuntimeException exception) {
            throw RemoteErrors.translate(exception.getStatus(), "documents");
        }
    }
}
