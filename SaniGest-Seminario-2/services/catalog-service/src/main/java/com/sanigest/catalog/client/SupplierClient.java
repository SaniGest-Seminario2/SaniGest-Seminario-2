package com.sanigest.catalog.client;

import com.sanigest.contract.purchasing.v1.GetSupplierRequest;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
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

    /** Same message if it does not exist, if it belongs to another company or if the id is not a UUID. */
    public static final String NOT_FOUND = "El proveedor no existe en la empresa";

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
        } catch (StatusRuntimeException e) {
            if (e.getStatus().getCode() == Status.Code.NOT_FOUND) {
                throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "mainSupplierId: " + NOT_FOUND);
            }
            throw RemoteErrors.translate(e.getStatus(), "proveedores");
        }
    }

    /**
     * Name to show on the record; {@code null} if it cannot be obtained. It is supplementary data: neither a role
     * without {@code SUPPLIERS_READ} nor Purchasing Service being down prevents seeing the item.
     */
    public String findName(long companyId, UUID supplierId, String authorization) {
        try {
            return fetchName(companyId, supplierId, authorization);
        } catch (StatusRuntimeException e) {
            var code = e.getStatus().getCode();
            if (code != Status.Code.PERMISSION_DENIED) {
                log.warn("No se pudo obtener el proveedor principal: companyId={}, supplierId={}, grpc={}", companyId,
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
