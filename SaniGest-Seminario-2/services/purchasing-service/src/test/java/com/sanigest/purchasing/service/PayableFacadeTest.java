package com.sanigest.purchasing.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.purchasing.client.CompanyPermissionClient;
import com.sanigest.purchasing.client.CurrentUserResolver;
import com.sanigest.purchasing.config.BusinessCalendar;
import com.sanigest.purchasing.dtos.CurrentUserIdentity;
import com.sanigest.purchasing.dtos.PayableDetail;
import com.sanigest.purchasing.dtos.PayableQuery;
import com.sanigest.purchasing.dtos.RegisterSupplierPaymentCommand;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.enums.PurchaseType;
import com.sanigest.purchasing.enums.SupplierPaymentMethod;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Accounts payable permissions: PAYABLES_READ to read, PAYABLES_MANAGE to pay, and also the read one of the type
 * (PURCHASES_READ for purchases and assets, EXPENSES_READ for expenses). A single query to Company Service.
 */
class PayableFacadeTest {

    private static final String TOKEN = "Bearer t";
    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");
    private static final UUID KEY = UUID.fromString("b6d0a3c2-1e4f-4a5b-8c7d-9e0f1a2b3c4d");
    private static final UUID ID = UUID.fromString("a1b2c3d4-e5f6-4a7b-8c9d-0e1f2a3b4c5d");
    /** 2027-01-25 at 12:00 in Santo Domingo. */
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2027-01-25T16:00:00Z"), ZoneOffset.UTC);
    private static final LocalDate TODAY = LocalDate.parse("2027-01-25");

    private final CurrentUserResolver users = mock(CurrentUserResolver.class);
    private final CompanyPermissionClient permissions = mock(CompanyPermissionClient.class);
    private final PayableService service = mock(PayableService.class);
    private final WithholdingService withholdings = mock(WithholdingService.class);
    private final PayableFacade facade = new PayableFacade(users, permissions, service, new BusinessCalendar(CLOCK),
        withholdings);

    @BeforeEach
    void actor() {
        when(users.resolve(TOKEN)).thenReturn(new CurrentUserIdentity(ACTOR, "Carla Contable"));
    }

    private com.sanigest.grpc.company.ClosedMonths closed = com.sanigest.grpc.company.ClosedMonths.NONE;

    private void grant(String... granted) {
        when(permissions.grant(eq(10L), anyCollection(), eq(TOKEN)))
            .thenReturn(new CompanyPermissionClient.Grant(Set.of(granted), closed, false));
    }

    private static PayableQuery query(PurchaseType type) {
        return new PayableQuery(10, 0, 20, "", null, null, type, null, null, null, false, null, TODAY, null);
    }

    private static RegisterSupplierPaymentCommand pay() {
        return new RegisterSupplierPaymentCommand(10, ID, new BigDecimal("10.00"), TODAY, SupplierPaymentMethod.CASH,
            com.sanigest.purchasing.support.PurchaseCommands.ACCOUNT, null, null, 1, KEY);
    }

    private static Purchase stored(PurchaseType type) {
        var purchase = mock(Purchase.class);
        when(purchase.getType()).thenReturn(type);
        return purchase;
    }

    private static ErrorCode code(Runnable call) {
        return assertThrows(ServiceException.class, call::run).getCode();
    }

    @Test
    void aPaymentIsNotRegisteredInAClosedMonth() {
        closed = new com.sanigest.grpc.company.ClosedMonths(TODAY);
        grant("PAYABLES_MANAGE", "PURCHASES_READ");
        assertEquals(ErrorCode.INVALID_ARGUMENT, code(() -> facade.register(pay(), TOKEN)));
        verify(service, never()).register(any(), any(), any(), any(), any());
    }

    @Test
    void listIsLimitedToTheReadableTypes() {
        grant("PAYABLES_READ", "PURCHASES_READ");

        facade.list(query(null), TOKEN, p -> p);

        verify(service).list(argThat(q -> q.visibleTypes().equals(EnumSet.of(PurchaseType.PURCHASE, PurchaseType.ASSET))
            && q.today().equals(TODAY)), any());
        verify(permissions, times(1)).grant(eq(10L), argThat(c -> c.containsAll(
            Set.of("PAYABLES_READ", "PURCHASES_READ", "EXPENSES_READ"))), eq(TOKEN));
    }

    @Test
    void agingIsLimitedToTheReadableTypes() {
        grant("PAYABLES_READ", "PURCHASES_READ");
        facade.bySupplier(query(null), TOKEN);
        verify(service).bySupplier(argThat(q ->
            q.visibleTypes().equals(EnumSet.of(PurchaseType.PURCHASE, PurchaseType.ASSET))));

        reset(permissions);
        grant("PURCHASES_READ");
        assertEquals(ErrorCode.PERMISSION_DENIED, code(() -> facade.bySupplier(query(null), TOKEN)));
    }

    @Test
    void readingRequiresPayablesReadAndSomeReadableType() {
        grant("PURCHASES_READ", "EXPENSES_READ");
        assertEquals(ErrorCode.PERMISSION_DENIED, code(() -> facade.list(query(null), TOKEN, p -> p)));

        reset(permissions);
        grant("PAYABLES_READ");
        assertEquals(ErrorCode.PERMISSION_DENIED, code(() -> facade.list(query(null), TOKEN, p -> p)));
        verify(service, never()).list(any(), any());
    }

    @Test
    void filteringByAnUnreadableTypeIsDenied() {
        grant("PAYABLES_READ", "PURCHASES_READ");

        assertEquals(ErrorCode.PERMISSION_DENIED, code(() -> facade.list(query(PurchaseType.EXPENSE), TOKEN, p -> p)));
    }

    @Test
    void detailRequiresTheReadPermissionOfItsType() {
        var expense = stored(PurchaseType.EXPENSE);
        when(service.get(10, ID, TODAY)).thenReturn(new PayableDetail(expense, List.of(), TODAY, null));

        grant("PAYABLES_READ", "PURCHASES_READ");
        assertEquals(ErrorCode.PERMISSION_DENIED, code(() -> facade.get(10, ID, TOKEN)));

        reset(permissions);
        grant("PAYABLES_READ", "EXPENSES_READ");
        assertSame(expense, facade.get(10, ID, TOKEN).purchase());
    }

    @Test
    void payingRequiresPayablesManage() {
        // PURCHASING_MANAGER and VIEWER: they read but do not pay.
        grant("PAYABLES_READ", "PURCHASES_READ", "EXPENSES_READ");

        assertEquals(ErrorCode.PERMISSION_DENIED, code(() -> facade.register(pay(), TOKEN)));
        verify(service, never()).register(any(), any(), any(), any(), any());
    }

    @Test
    void accountantPaysWithTheReadableTypesAndItsDisplayName() {
        grant("PAYABLES_READ", "PAYABLES_MANAGE", "PURCHASES_READ", "EXPENSES_READ");
        when(service.findByIdempotencyKey(10, KEY)).thenReturn(Optional.empty());

        facade.register(pay(), TOKEN);

        verify(service).register(any(), eq(EnumSet.allOf(PurchaseType.class)), eq(ACTOR), eq("Carla Contable"),
            eq(TODAY));
    }

    @Test
    void aRepeatedKeyReturnsTheFirstPaymentWithoutWriting() {
        grant("PAYABLES_MANAGE", "PURCHASES_READ");
        var first = mock(com.sanigest.purchasing.dtos.SupplierPaymentResult.class);
        when(service.findByIdempotencyKey(10, KEY)).thenReturn(Optional.of(first));

        assertSame(first, facade.register(pay(), TOKEN));
        verify(service, never()).register(any(), any(), any(), any(), any());
    }

    @Test
    void aConcurrentDuplicateKeyReturnsThePaymentOfTheOtherRequest() {
        grant("PAYABLES_MANAGE", "PURCHASES_READ");
        var other = mock(com.sanigest.purchasing.dtos.SupplierPaymentResult.class);
        when(service.findByIdempotencyKey(10, KEY)).thenReturn(Optional.empty()).thenReturn(Optional.of(other));
        when(service.register(any(), any(), any(), any(), any()))
            .thenThrow(new DuplicateIdempotencyKeyException(new RuntimeException()));

        assertSame(other, facade.register(pay(), TOKEN));
    }

    @Test
    void anUnknownAuthorNameFallsBackToUsuario() {
        when(users.resolve(TOKEN)).thenReturn(new CurrentUserIdentity(ACTOR));
        grant("PAYABLES_MANAGE", "PURCHASES_READ");
        when(service.findByIdempotencyKey(10, KEY)).thenReturn(Optional.empty());

        facade.register(pay(), TOKEN);

        verify(service).register(any(), any(), eq(ACTOR), eq(PayableFacade.UNKNOWN_AUTHOR), any());
    }
}
