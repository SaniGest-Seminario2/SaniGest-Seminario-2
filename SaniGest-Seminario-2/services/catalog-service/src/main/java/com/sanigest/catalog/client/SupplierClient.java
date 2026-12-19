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
 * Proveedor principal de un artículo, que vive en Purchasing Service. Se consulta con el JWT del usuario, así que
 * Purchasing Service aplica su propio permiso ({@code SUPPLIERS_READ}) y el filtro por empresa. Llamada remota con
 * deadline: invocarla fuera de la transacción.
 */
@Component
public class SupplierClient {

    private static final Logger log = LoggerFactory.getLogger(SupplierClient.class);

    /** Mismo mensaje si no existe, si es de otra empresa o si el id no es un UUID. */
    public static final String NOT_FOUND = "El proveedor no existe en la empresa";

    private final SupplierServiceClient client;

    public SupplierClient(SupplierServiceClient client) {
        this.client = Objects.requireNonNull(client, "client");
    }

    /**
     * Nombre de un proveedor que se va a asignar. Fail-closed: si no se puede comprobar, no se guarda.
     *
     * @throws ServiceException INVALID_ARGUMENT en {@code mainSupplierId} si no existe en la empresa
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
     * Nombre para mostrar en la ficha; {@code null} si no se puede obtener. Es un dato complementario: ni un rol sin
     * {@code SUPPLIERS_READ} ni una caída de Purchasing Service impiden ver el artículo.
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
