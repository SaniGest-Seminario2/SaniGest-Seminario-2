package com.sanigest.authorization.client;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import com.sanigest.contract.company.v1.CheckPermissionsRequest;
import com.sanigest.contract.company.v1.CheckPermissionsResponse;
import com.sanigest.contract.company.v1.PermissionDecision;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.RemoteErrors;
import com.sanigest.errors.exceptions.ServiceException;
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
        when(company.checkPermissions(any(), eq(TOKEN))).thenReturn(response(true, "SUPPLIERS_CREATE", true));

        assertDoesNotThrow(() -> client.requirePermission(10, "SUPPLIERS_CREATE", TOKEN));

        var captor = ArgumentCaptor.forClass(CheckPermissionsRequest.class);
        verify(company).checkPermissions(captor.capture(), eq(TOKEN));
        assertEquals(10, captor.getValue().getCompanyId());
        assertEquals("SUPPLIERS_CREATE", captor.getValue().getPermissions(0));
    }

    @Test
    void deniedPermissionIsPermissionDeniedWithGenericMessage() {
        when(company.checkPermissions(any(), eq(TOKEN))).thenReturn(response(false, "SUPPLIERS_CREATE", false));
        var exception = assertThrows(ServiceException.class,
            () -> client.requirePermission(10, "SUPPLIERS_CREATE", TOKEN));
        assertEquals(ErrorCode.PERMISSION_DENIED, exception.getCode());
        assertEquals(RemoteErrors.DENIED, exception.getMessage());
    }

    @Test
    void ambiguousResponseIsDenied() {
        when(company.checkPermissions(any(), eq(TOKEN))).thenReturn(response(true, "OTHER", true));
        assertThrows(ServiceException.class, () -> client.requirePermission(10, "SUPPLIERS_CREATE", TOKEN));
    }

    @Test
    void unavailableDependencyNeverGrants() {
        when(company.checkPermissions(any(), eq(TOKEN))).thenThrow(Status.UNAVAILABLE.asRuntimeException());
        var exception = assertThrows(ServiceException.class,
            () -> client.requirePermission(10, "SUPPLIERS_CREATE", TOKEN));
        assertEquals(ErrorCode.UNAVAILABLE, exception.getCode());

        when(company.checkPermissions(any(), eq(TOKEN))).thenThrow(Status.DEADLINE_EXCEEDED.asRuntimeException());
        exception = assertThrows(ServiceException.class, () -> client.requirePermission(10, "SUPPLIERS_CREATE", TOKEN));
        assertEquals(ErrorCode.DEADLINE_EXCEEDED, exception.getCode());
    }

    @Test
    void grantedPermissionsReturnsOnlyExplicitlyAllowedDecisions() {
        when(company.checkPermissions(any(), eq(TOKEN))).thenReturn(CheckPermissionsResponse.newBuilder()
            .setAllowed(false)
            .addDecisions(PermissionDecision.newBuilder().setPermission("PURCHASES_READ").setAllowed(false))
            .addDecisions(PermissionDecision.newBuilder().setPermission("EXPENSES_READ").setAllowed(true))
            .addDecisions(PermissionDecision.newBuilder().setPermission("OTHER").setAllowed(true))
            .build());
        assertEquals(java.util.Set.of("EXPENSES_READ"),
            client.grantedPermissions(10, java.util.List.of("PURCHASES_READ", "EXPENSES_READ"), TOKEN));
    }

    @Test
    void theGrantCarriesTheSettingsOfTheCompany() {
        when(company.checkPermissions(any(), eq(TOKEN))).thenReturn(response(true, "INVOICES_CREATE", true).toBuilder()
            .setMaxInvoicesPerMonth(50).setAllowNegativeStock(true).setClosedThrough("2026-11-30").build());

        var grant = client.requireGrant(10, "INVOICES_CREATE", TOKEN);

        assertEquals(new CompanyPermissionClient.Grant(java.util.Set.of("INVOICES_CREATE"),
            new com.sanigest.grpc.company.ClosedMonths(java.time.LocalDate.of(2026, 11, 30)), 50, true), grant);
    }

    @Test
    void aSummaryThatContradictsTheDecisionIsDenied() {
        when(company.checkPermissions(any(), eq(TOKEN))).thenReturn(response(false, "INVOICES_CREATE", true));
        assertThrows(ServiceException.class, () -> client.requirePermission(10, "INVOICES_CREATE", TOKEN));
    }

    private static CheckPermissionsResponse response(boolean allowed, String permission, boolean decision) {
        return CheckPermissionsResponse.newBuilder().setAllowed(allowed)
            .addDecisions(PermissionDecision.newBuilder().setPermission(permission).setAllowed(decision)).build();
    }
}
