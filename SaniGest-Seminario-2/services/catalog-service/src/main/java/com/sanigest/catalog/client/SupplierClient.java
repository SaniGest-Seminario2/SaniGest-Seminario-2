package com.sanigest.catalog.client;

import com.sanigest.catalog.exceptions.SupplierErrors;
import com.sanigest.contract.purchasing.v1.GetSupplierRequest;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.RemoteErrors;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.grpc.purchasing.SupplierServiceClient;

import io.grpc.Status;
import io.grpc.StatusRuntimeException;

import java.util.Objects;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * An item's main supplier, who lives in Purchasing Service. It is queried with the user's JWT, so Purchasing
 * Service applies its own permission ({@code SUPPLIERS_READ}) and the company filter. Remote call with a
 * deadline: call it outside the transaction.
 */
@Component
public class SupplierClient {

    private static final Logger log = LoggerFactory.getLogger(SupplierClient.class);

    private final SupplierServiceClient client;

    public SupplierClient(SupplierServiceClient client) {
        this.client = Objects.requireNonNull(client, "client");
    }

    /**
     * Name of a supplier about to be assigned. Fail-closed: if it cannot be checked, it is not saved.
     *
     * @throws ServiceException INVALID_ARGUMENT in {@code mainSupplierId} if it does not exist in the
     * company
     */
    public String requireName(long companyId, UUID supplierId, String authorization) {
        try {
            return fetchName(companyId, supplierId, authorization);
        } catch (StatusRuntimeException exception) {
            if (exception.getStatus().getCode() == Status.Code.NOT_FOUND) {
                throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "mainSupplierId: " + SupplierErrors.NOT_FOUND);
            }
            throw RemoteErrors.translate(exception.getStatus(), "suppliers");
        }
    }

    /**
     * Name to show on the record; {@code null} if it cannot be obtained. It is supplementary data: neither a role
     * without {@code SUPPLIERS_READ} nor Purchasing Service being down prevents seeing the item.
     */
    public String findName(long companyId, UUID supplierId, String authorization) {
        try {
            return fetchName(companyId, supplierId, authorization);
        } catch (StatusRuntimeException exception) {
            var code = exception.getStatus().getCode();
            if (code != Status.Code.PERMISSION_DENIED) {
                log.warn("Could not obtain the main supplier: companyId={}, supplierId={}, grpc={}", companyId,
                    supplierId, code);
            }
            return null;
        }
    }

    private String fetchName(long companyId, UUID supplierId, String authorization) {
        return client.getSupplier(GetSupplierRequest.newBuilder()
            .setCompanyId(companyId).setSupplierId(supplierId.toString()).build(), authorization).getName();
    }
}
