package com.sanigest.billing.utils.facade;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.sanigest.authorization.client.CompanyPermissionClient;
import com.sanigest.authorization.client.CurrentUserResolver;
import com.sanigest.billing.client.InvoiceSenderClient;
import com.sanigest.billing.dtos.query.CustomerPaymentsQuery;
import com.sanigest.billing.dtos.view.CustomerPayment;
import com.sanigest.billing.service.ReceivableService;
import com.sanigest.billing.utils.time.BusinessCalendar;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.paging.PageResult;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Permissions of a customer's collections. */
class ReceivableFacadeTest {

    private static final String TOKEN = "Bearer t";
    private static final Set<String> BOTH = Set.of("RECEIVABLES_READ", "PAYMENTS_READ");
    private static final CustomerPaymentsQuery QUERY = new CustomerPaymentsQuery(10, UUID.randomUUID(), 0, 20);

    private final CompanyPermissionClient permissions = mock(CompanyPermissionClient.class);
    private final ReceivableService service = mock(ReceivableService.class);
    private final ReceivableFacade facade = new ReceivableFacade(mock(CurrentUserResolver.class), permissions, service,
        mock(BusinessCalendar.class), mock(InvoiceSenderClient.class));

    @Test
    void withBothPermissionsItListsThem() {
        var page = new PageResult<CustomerPayment>(List.of(), 0, 20, 0, 0);
        when(permissions.grantedPermissions(10, BOTH, TOKEN)).thenReturn(BOTH);
        when(service.listCustomerPayments(QUERY)).thenReturn(page);
        assertSame(page, facade.listCustomerPayments(QUERY, TOKEN));
    }

    @ParameterizedTest
    @ValueSource(strings = {"RECEIVABLES_READ", "PAYMENTS_READ"})
    void withOnlyOneItIsRejected(String granted) {
        when(permissions.grantedPermissions(10, BOTH, TOKEN)).thenReturn(Set.of(granted));
        var rejected = assertThrows(ServiceException.class, () -> facade.listCustomerPayments(QUERY, TOKEN));
        assertEquals(ErrorCode.PERMISSION_DENIED, rejected.getCode());
        verifyNoInteractions(service);
    }
}
