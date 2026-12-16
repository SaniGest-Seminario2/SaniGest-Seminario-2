package com.sanigest.purchasing.client;

import com.sanigest.contract.company.v1.CheckPermissionsRequest;
import com.sanigest.contract.company.v1.CheckPermissionsResponse;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.grpc.company.CompanyServiceClient;

import io.grpc.StatusRuntimeException;

import java.util.Objects;

import org.springframework.stereotype.Component;

/**
 * Autorización distribuida: los roles y permisos por empresa viven en Company Service, que evalúa la membresía ACTIVE
 * del usuario del JWT reenviado ({@code CheckPermissions}). Sin caché: una suspensión o un cambio de rol aplica en la
 * siguiente llamada.
 * <p>
 * <b>Fail-closed</b>: cualquier error o respuesta ambigua es denegación, nunca permiso concedido. Llamada remota con
 * deadline: invocarla fuera de la transacción.
 */
@Component
public class CompanyPermissionClient {

    private final CompanyServiceClient client;

    public CompanyPermissionClient(CompanyServiceClient client) {
        this.client = Objects.requireNonNull(client, "client");
    }

    /** @throws ServiceException PERMISSION_DENIED con mensaje genérico si el permiso no está concedido */
    public void requirePermission(long companyId, String permission, String authorization) {
        CheckPermissionsResponse response;
        try {
            response = client.checkPermissions(CheckPermissionsRequest.newBuilder()
                .setCompanyId(companyId).addPermissions(permission).build(), authorization);
        } catch (StatusRuntimeException e) {
            throw RemoteErrors.translate(e.getStatus(), "empresas");
        }
        boolean granted = response.getAllowed()
            && response.getDecisionsList().stream()
                .anyMatch(d -> permission.equals(d.getPermission()) && d.getAllowed());
        if (!granted) {
            throw new ServiceException(ErrorCode.PERMISSION_DENIED, RemoteErrors.DENIED);
        }
    }
}
