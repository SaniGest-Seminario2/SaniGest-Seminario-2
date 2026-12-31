package com.sanigest.customer.client;

import com.sanigest.contract.company.v1.CheckPermissionsRequest;
import com.sanigest.contract.company.v1.CheckPermissionsResponse;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.grpc.company.CompanyServiceClient;

import io.grpc.StatusRuntimeException;

import java.util.Objects;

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

    /** @throws ServiceException PERMISSION_DENIED with a generic message if the permission is not granted */
    public void requirePermission(long companyId, String permission, String authorization) {
        CheckPermissionsResponse response;
        try {
            response = client.checkPermissions(CheckPermissionsRequest.newBuilder()
                .setCompanyId(companyId).addPermissions(permission).build(), authorization);
        } catch (StatusRuntimeException e) {
            throw RemoteErrors.translate(e.getStatus(), "companies");
        }
        boolean granted = response.getAllowed()
            && response.getDecisionsList().stream()
                .anyMatch(d -> permission.equals(d.getPermission()) && d.getAllowed());
        if (!granted) {
            throw new ServiceException(ErrorCode.PERMISSION_DENIED, RemoteErrors.DENIED);
        }
    }
}
