package com.sanigest.billing.client;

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

    /**
     * @return los meses cerrados, que debe comprobar quien escribe algo con fecha
     * @throws ServiceException PERMISSION_DENIED con mensaje genérico si el permiso no está concedido
     */
    public ClosedMonths requirePermission(long companyId, String permission, String authorization) {
        var response = check(companyId, Set.of(permission), authorization);
        require(granted(response, Set.of(permission)), permission);
        return ClosedMonths.of(response);
    }

    /** Como {@link #requirePermission}, si basta uno de {@code permissions}. */
    public void requireAnyPermission(long companyId, Set<String> permissions, String authorization) {
        if (grantedPermissions(companyId, permissions, authorization).isEmpty()) {
            throw new ServiceException(ErrorCode.PERMISSION_DENIED, RemoteErrors.DENIED);
        }
    }

    /**
     * @param invoicesPerMonth facturas al mes que incluye el plan de la empresa; 0 = sin límite
     */
    public record InvoicingTerms(int invoicesPerMonth, ClosedMonths closedMonths) {}

    /** Como {@link #requirePermission}, más el límite de facturas del plan. */
    public InvoicingTerms requirePermissionAndInvoiceLimit(long companyId, String permission, String authorization) {
        var response = check(companyId, Set.of(permission), authorization);
        require(granted(response, Set.of(permission)), permission);
        return new InvoicingTerms(response.getMaxInvoicesPerMonth(), ClosedMonths.of(response));
    }

    /** Sobre el resultado de {@link #grantedPermissions}: PERMISSION_DENIED genérico si falta {@code permission}. */
    public static void require(Set<String> granted, String permission) {
        if (!granted.contains(permission)) {
            throw new ServiceException(ErrorCode.PERMISSION_DENIED, RemoteErrors.DENIED);
        }
    }

    /**
     * Cuáles de {@code permissions} tiene concedidos el usuario, en una sola llamada. Solo cuenta una decisión
     * explícita {@code allowed}.
     */
    public Set<String> grantedPermissions(long companyId, Collection<String> permissions, String authorization) {
        return granted(check(companyId, permissions, authorization), permissions);
    }

    private CheckPermissionsResponse check(long companyId, Collection<String> permissions, String authorization) {
        try {
            return client.checkPermissions(CheckPermissionsRequest.newBuilder()
                .setCompanyId(companyId).addAllPermissions(Set.copyOf(permissions)).build(), authorization);
        } catch (StatusRuntimeException e) {
            throw RemoteErrors.translate(e.getStatus(), "empresas");
        }
    }

    private static Set<String> granted(CheckPermissionsResponse response, Collection<String> permissions) {
        return response.getDecisionsList().stream()
            .filter(d -> d.getAllowed() && permissions.contains(d.getPermission()))
            .map(d -> d.getPermission())
            .collect(Collectors.toUnmodifiableSet());
    }
}
