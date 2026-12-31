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
     * @return the closed months, which whoever writes something dated must check
     * @throws ServiceException PERMISSION_DENIED with a generic message if the permission is not
     * granted
     */
    public ClosedMonths requirePermission(long companyId, String permission, String authorization) {
        var response = check(companyId, Set.of(permission), authorization);
        require(granted(response, Set.of(permission)), permission);
        return ClosedMonths.of(response);
    }

    /** Like {@link #requirePermission}, if one of {@code permissions} is enough. */
    public void requireAnyPermission(long companyId, Set<String> permissions, String authorization) {
        if (grantedPermissions(companyId, permissions, authorization).isEmpty()) {
            throw new ServiceException(ErrorCode.PERMISSION_DENIED, RemoteErrors.DENIED);
        }
    }

    /**
     * @param invoicesPerMonth invoices per month that the company's plan includes; 0 = no limit
     * @param allowNegativeStock the company sells what it does not have
     */
    public record InvoicingTerms(int invoicesPerMonth, ClosedMonths closedMonths, boolean allowNegativeStock) {}

    /** Like {@link #requirePermission}, plus the plan's invoice limit and the stock setting. */
    public InvoicingTerms requirePermissionAndInvoiceLimit(long companyId, String permission, String authorization) {
        var response = check(companyId, Set.of(permission), authorization);
        require(granted(response, Set.of(permission)), permission);
        return new InvoicingTerms(response.getMaxInvoicesPerMonth(), ClosedMonths.of(response),
            response.getAllowNegativeStock());
    }

    /** On the result of {@link #grantedPermissions}: generic PERMISSION_DENIED if {@code permission} is missing. */
    public static void require(Set<String> granted, String permission) {
        if (!granted.contains(permission)) {
            throw new ServiceException(ErrorCode.PERMISSION_DENIED, RemoteErrors.DENIED);
        }
    }

    /**
     * Which of {@code permissions} the user has been granted, in a single call. Only an explicit
     * {@code allowed} decision counts.
     */
    public Set<String> grantedPermissions(long companyId, Collection<String> permissions, String authorization) {
        return granted(check(companyId, permissions, authorization), permissions);
    }

    private CheckPermissionsResponse check(long companyId, Collection<String> permissions, String authorization) {
        try {
            return client.checkPermissions(CheckPermissionsRequest.newBuilder()
                .setCompanyId(companyId).addAllPermissions(Set.copyOf(permissions)).build(), authorization);
        } catch (StatusRuntimeException e) {
            throw RemoteErrors.translate(e.getStatus(), "companies");
        }
    }

    private static Set<String> granted(CheckPermissionsResponse response, Collection<String> permissions) {
        return response.getDecisionsList().stream()
            .filter(d -> d.getAllowed() && permissions.contains(d.getPermission()))
            .map(d -> d.getPermission())
            .collect(Collectors.toUnmodifiableSet());
    }
}
