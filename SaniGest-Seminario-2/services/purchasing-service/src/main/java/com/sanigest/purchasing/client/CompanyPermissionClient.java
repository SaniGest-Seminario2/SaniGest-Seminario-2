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
 * Distributed authorization: the roles and permissions per company live in Company Service, which evaluates the
 * ACTIVE membership of the forwarded JWT's user ({@code CheckPermissions}). No cache: a suspension or a role change
 * applies on the next call.
 * <p>
 * <b>Fail-closed</b>: any error or ambiguous response is a denial, never a granted permission. Remote call with a
 * deadline: call it outside the transaction.
 */
@Component
public class CompanyPermissionClient {

    private final CompanyServiceClient client;

    public CompanyPermissionClient(CompanyServiceClient client) {
        this.client = Objects.requireNonNull(client, "client");
    }

    /**
     * Permissions granted and closed months: whoever writes something dated checks them.
     *
     * @param allowNegativeStock the company lets its stock go below zero
     */
    public record Grant(Set<String> permissions, ClosedMonths closedMonths, boolean allowNegativeStock) {}

    /**
     * @return the closed months, which whoever writes something dated must check
     * @throws ServiceException PERMISSION_DENIED with a generic message if the permission is not
     * granted
     */
    public ClosedMonths requirePermission(long companyId, String permission, String authorization) {
        var grant = grant(companyId, Set.of(permission), authorization);
        if (!grant.permissions().contains(permission)) {
            throw new ServiceException(ErrorCode.PERMISSION_DENIED, RemoteErrors.DENIED);
        }
        return grant.closedMonths();
    }

    /**
     * Which of {@code permissions} the user has been granted, in a single call (e.g. the list of purchases and
     * expenses, which shows the types the role can read). Only an explicit {@code allowed} decision counts.
     */
    public Set<String> grantedPermissions(long companyId, Collection<String> permissions, String authorization) {
        return grant(companyId, permissions, authorization).permissions();
    }

    /** Like {@link #grantedPermissions}, plus the closed months and the stock setting. */
    public Grant grant(long companyId, Collection<String> permissions, String authorization) {
        CheckPermissionsResponse response;
        try {
            response = client.checkPermissions(CheckPermissionsRequest.newBuilder()
                .setCompanyId(companyId).addAllPermissions(Set.copyOf(permissions)).build(), authorization);
        } catch (StatusRuntimeException e) {
            throw RemoteErrors.translate(e.getStatus(), "companies");
        }
        var granted = response.getDecisionsList().stream()
            .filter(d -> d.getAllowed() && permissions.contains(d.getPermission()))
            .map(d -> d.getPermission())
            .collect(Collectors.toUnmodifiableSet());
        return new Grant(granted, ClosedMonths.of(response), response.getAllowNegativeStock());
    }
}
