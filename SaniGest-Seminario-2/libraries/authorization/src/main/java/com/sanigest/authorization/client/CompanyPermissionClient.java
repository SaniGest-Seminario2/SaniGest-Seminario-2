package com.sanigest.authorization.client;

import com.sanigest.contract.company.v1.CheckPermissionsRequest;
import com.sanigest.contract.company.v1.CheckPermissionsResponse;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.RemoteErrors;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.grpc.company.ClosedMonths;
import com.sanigest.grpc.company.CompanyServiceClient;

import io.grpc.StatusRuntimeException;

import java.util.Collection;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Distributed authorization: the roles and permissions per company live in Company Service, which evaluates the
 * ACTIVE membership of the forwarded JWT's user ({@code CheckPermissions}). No cache: a suspension or a role change
 * applies on the next call.
 * <p>
 * <b>Fail-closed</b>: any error or ambiguous response is a denial, never a granted permission. Remote call with a
 * deadline: call it outside the transaction.
 */
public class CompanyPermissionClient {

    private final CompanyServiceClient client;

    public CompanyPermissionClient(CompanyServiceClient client) {
        this.client = Objects.requireNonNull(client, "client");
    }

    /**
     * What Company Service answers in a single call.
     *
     * @param permissions which of the requested ones are granted
     * @param closedMonths whoever writes something dated must check them
     * @param invoicesPerMonth invoices per month that the company's plan includes; 0 = no limit
     * @param allowNegativeStock the company sells what it does not have
     */
    public record Grant(Set<String> permissions, ClosedMonths closedMonths, int invoicesPerMonth, boolean allowNegativeStock) {}

    /**
     * @return the closed months, which whoever writes something dated must check
     * @throws ServiceException PERMISSION_DENIED with a generic message if the permission is not
     * granted
     */
    public ClosedMonths requirePermission(long companyId, String permission, String authorization) {
        return requireGrant(companyId, permission, authorization).closedMonths();
    }

    /** Like {@link #requirePermission}, plus the settings of the company. */
    public Grant requireGrant(long companyId, String permission, String authorization) {
        var response = check(companyId, Set.of(permission), authorization);
        var grant = requestGrant(response, Set.of(permission));
        // The summary and the decision must agree.
        if (!response.getAllowed()) throw denied();
        require(grant.permissions(), permission);
        return grant;
    }

    /** Like {@link #requirePermission}, if one of {@code permissions} is enough. */
    public void requireAnyPermission(long companyId, Set<String> permissions, String authorization) {
        if (grantedPermissions(companyId, permissions, authorization).isEmpty()) throw denied();
    }

    /** On the result of {@link #grantedPermissions}: generic PERMISSION_DENIED if {@code permission} is missing. */
    public static void require(Set<String> granted, String permission) {
        if (!granted.contains(permission)) throw denied();
    }

    /**
     * Which of {@code permissions} the user has been granted, in a single call. Only an explicit
     * {@code allowed} decision counts.
     */
    public Set<String> grantedPermissions(long companyId, Collection<String> permissions, String authorization) {
        return requestGrant(companyId, permissions, authorization).permissions();
    }

    /** Like {@link #grantedPermissions}, plus the settings of the company. */
    public Grant requestGrant(long companyId, Collection<String> permissions, String authorization) {
        return requestGrant(check(companyId, permissions, authorization), permissions);
    }

    private CheckPermissionsResponse check(long companyId, Collection<String> permissions, String authorization) {
        try {
            return client.checkPermissions(CheckPermissionsRequest.newBuilder()
                .setCompanyId(companyId).addAllPermissions(Set.copyOf(permissions)).build(), authorization);
        } catch (StatusRuntimeException exception) {
            throw RemoteErrors.translate(exception.getStatus(), "companies");
        }
    }

    private static Grant requestGrant(CheckPermissionsResponse response, Collection<String> permissions) {
        var granted = response.getDecisionsList().stream()
            .filter(permissionDecision -> permissionDecision.getAllowed()
                && permissions.contains(permissionDecision.getPermission()))
            .map(permissionDecision -> permissionDecision.getPermission())
            .collect(Collectors.toUnmodifiableSet());
        return new Grant(granted, ClosedMonths.of(response), response.getMaxInvoicesPerMonth(), response.getAllowNegativeStock());
    }

    private static ServiceException denied() {
        return new ServiceException(ErrorCode.PERMISSION_DENIED, RemoteErrors.DENIED);
    }
}
