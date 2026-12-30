package com.sanigest.customer.client;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import com.sanigest.contract.company.v1.CheckPermissionsRequest;
import com.sanigest.contract.company.v1.CheckPermissionsResponse;
import com.sanigest.contract.company.v1.PermissionDecision;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.grpc.company.CompanyServiceClient;

import io.grpc.Status;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** The remote authorization is fail-closed: only an explicit "allowed" for the requested permission grants access. */
class CompanyPermissionClientTest {

    private static final String TOKEN = "Bearer t";

    private final CompanyServiceClient company = mock(CompanyServiceClient.class);
    private final CompanyPermissionClient client = new CompanyPermissionClient(company);

    @Test
    void grantedPermissionPassesAndAsksForTheRightCompanyAndPermission() {
        when(company.checkPermissions(any(), eq(TOKEN))).thenReturn(response(true, "CUSTOMERS_CREATE", true));

        assertDoesNotThrow(() -> client.requirePermission(10, "CUSTOMERS_CREATE", TOKEN));

        var captor = ArgumentCaptor.forClass(CheckPermissionsRequest.class);
        verify(company).checkPermissions(captor.capture(), eq(TOKEN));
        assertEquals(10, captor.getValue().getCompanyId());
        assertEquals("CUSTOMERS_CREATE", captor.getValue().getPermissions(0));
    }

    @Test
    void deniedPermissionIsPermissionDeniedWithGenericMessage() {
        when(company.checkPermissions(any(), eq(TOKEN))).thenReturn(response(false, "CUSTOMERS_CREATE", false));
        var e = assertThrows(ServiceException.class, () -> client.requirePermission(10, "CUSTOMERS_CREATE", TOKEN));
        assertEquals(ErrorCode.PERMISSION_DENIED, e.getCode());
        assertEquals(RemoteErrors.DENIED, e.getMessage());
    }

    @Test
    void ambiguousResponseIsDenied() {
        when(company.checkPermissions(any(), eq(TOKEN))).thenReturn(response(true, "OTHER", true));
        assertThrows(ServiceException.class, () -> client.requirePermission(10, "CUSTOMERS_CREATE", TOKEN));
    }

    @Test
    void unavailableDependencyNeverGrants() {
        when(company.checkPermissions(any(), eq(TOKEN))).thenThrow(Status.UNAVAILABLE.asRuntimeException());
        var e = assertThrows(ServiceException.class, () -> client.requirePermission(10, "CUSTOMERS_CREATE", TOKEN));
        assertEquals(ErrorCode.UNAVAILABLE, e.getCode());

        when(company.checkPermissions(any(), eq(TOKEN))).thenThrow(Status.DEADLINE_EXCEEDED.asRuntimeException());
        e = assertThrows(ServiceException.class, () -> client.requirePermission(10, "CUSTOMERS_CREATE", TOKEN));
        assertEquals(ErrorCode.DEADLINE_EXCEEDED, e.getCode());
    }

    private static CheckPermissionsResponse response(boolean allowed, String permission, boolean decision) {
        return CheckPermissionsResponse.newBuilder().setAllowed(allowed)
            .addDecisions(PermissionDecision.newBuilder().setPermission(permission).setAllowed(decision)).build();
    }
}
