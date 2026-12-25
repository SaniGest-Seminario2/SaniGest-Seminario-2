package com.sanigest.purchasing.client;

import com.sanigest.contract.company.v1.CheckPermissionsRequest;
import com.sanigest.contract.company.v1.CheckPermissionsResponse;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.grpc.company.ClosedMonths;
import com.sanigest.grpc.company.CompanyServiceClient;

import io.grpc.StatusRuntimeException;

import java.util.Collection;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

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

    /** Permisos concedidos y meses cerrados: los comprueba quien escribe algo con fecha. */
    public record Grant(Set<String> permissions, ClosedMonths closedMonths) {}

    /**
     * @return los meses cerrados, que debe comprobar quien escribe algo con fecha
     * @throws ServiceException PERMISSION_DENIED con mensaje genérico si el permiso no está concedido
     */
    public ClosedMonths requirePermission(long companyId, String permission, String authorization) {
        var grant = grant(companyId, Set.of(permission), authorization);
        if (!grant.permissions().contains(permission)) {
            throw new ServiceException(ErrorCode.PERMISSION_DENIED, RemoteErrors.DENIED);
        }
        return grant.closedMonths();
    }

    /**
     * Cuáles de {@code permissions} tiene concedidos el usuario, en una sola llamada (p. ej. el listado de compras y
     * gastos, que muestra los tipos que el rol puede leer). Solo cuenta una decisión explícita {@code allowed}.
     */
    public Set<String> grantedPermissions(long companyId, Collection<String> permissions, String authorization) {
        return grant(companyId, permissions, authorization).permissions();
    }

    /** Como {@link #grantedPermissions}, más los meses cerrados. */
    public Grant grant(long companyId, Collection<String> permissions, String authorization) {
        CheckPermissionsResponse response;
        try {
            response = client.checkPermissions(CheckPermissionsRequest.newBuilder()
                .setCompanyId(companyId).addAllPermissions(Set.copyOf(permissions)).build(), authorization);
        } catch (StatusRuntimeException e) {
            throw RemoteErrors.translate(e.getStatus(), "empresas");
        }
        var granted = response.getDecisionsList().stream()
            .filter(d -> d.getAllowed() && permissions.contains(d.getPermission()))
            .map(d -> d.getPermission())
            .collect(Collectors.toUnmodifiableSet());
        return new Grant(granted, ClosedMonths.of(response));
    }
}
