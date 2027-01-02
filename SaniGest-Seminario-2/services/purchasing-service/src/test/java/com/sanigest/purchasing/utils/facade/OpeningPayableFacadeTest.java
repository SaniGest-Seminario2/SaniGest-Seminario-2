package com.sanigest.purchasing.utils.facade;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.sanigest.authorization.client.CompanyPermissionClient;
import com.sanigest.authorization.client.CurrentUserResolver;
import com.sanigest.authorization.dtos.CurrentUserIdentity;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.purchasing.dtos.command.OpeningPayable;
import com.sanigest.purchasing.enums.type.PurchaseType;
import com.sanigest.purchasing.exceptions.OpeningPayableErrors;
import com.sanigest.purchasing.service.OpeningPayableService;
import com.sanigest.purchasing.utils.time.BusinessCalendar;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

/** Permissions and rules of each row, before writing. */
class OpeningPayableFacadeTest {

    private static final String TOKEN = "Bearer t";
    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");
    private static final UUID ID = UUID.fromString("a1b2c3d4-e5f6-4a7b-8c9d-0e1f2a3b4c5d");
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2027-01-25T16:00:00Z"), ZoneOffset.UTC);

    private final CurrentUserResolver users = mock(CurrentUserResolver.class);
    private final CompanyPermissionClient permissions = mock(CompanyPermissionClient.class);
    private final OpeningPayableService service = mock(OpeningPayableService.class);
    private final OpeningPayableFacade facade = new OpeningPayableFacade(users, permissions, service, new BusinessCalendar(CLOCK));

    private void grant(String... granted) {
        when(users.resolve(TOKEN)).thenReturn(new CurrentUserIdentity(ACTOR, "Ana"));
        when(permissions.grantedPermissions(eq(10L), anyCollection(), eq(TOKEN))).thenReturn(Set.of(granted));
    }

    private static OpeningPayable row(PurchaseType type, String number, String date, String balance) {
        return new OpeningPayable(null, "Edesur", type, number, date == null ? null : LocalDate.parse(date), null,
            new BigDecimal(balance), null);
    }

    private ServiceException rejected(OpeningPayable... rows) {
        var exception = assertThrows(ServiceException.class, () -> facade.importAll(10, List.of(rows), false, TOKEN));
        verifyNoInteractions(service);
        return exception;
    }

    @Test
    void normalizesEachRow() {
        grant("PAYABLES_MANAGE", "PURCHASES_READ");

        facade.importAll(10, List.of(row(null, " F-1 ", "2026-11-10", "100")), true, TOKEN);

        var day = LocalDate.parse("2026-11-10");
        verify(service).importAll(10, List.of(new OpeningPayable(null, "Edesur", PurchaseType.PURCHASE, "F-1", day, day,
            new BigDecimal("100.00"), new BigDecimal("0.00"))), ACTOR, true);
    }

    @Test
    void theTypesTheUserCannotReadAreRejected() {
        grant("PAYABLES_MANAGE", "PURCHASES_READ");
        assertEquals("rows[1].type: " + OpeningPayableErrors.TYPE_DENIED, rejected(row(PurchaseType.ASSET, "F-1", "2026-11-10", "1"),
            row(PurchaseType.EXPENSE, "F-2", "2026-11-10", "1")).getMessage());

        facade.delete(10, ID, TOKEN);
        verify(service).delete(10, ID, EnumSet.of(PurchaseType.PURCHASE, PurchaseType.ASSET), ACTOR);
    }

    @Test
    void withoutPermissionNothingIsWritten() {
        grant("PAYABLES_READ", "PURCHASES_READ", "EXPENSES_READ");
        assertEquals(ErrorCode.PERMISSION_DENIED, rejected(row(null, "F-1", "2026-11-10", "1")).getCode());
        assertThrows(ServiceException.class, () -> facade.delete(10, ID, TOKEN));
        verifyNoInteractions(service);
    }

    @Test
    void invalidRowsFailBeforeAnyRemoteCall() {
        assertEquals("rows[0].balance: greaterThan(min=0); rows[0].documentDate: required; rows[0].number: required; rows[1].balance: maxDecimals(max=2); rows[1].documentDate: dateInFuture",
            rejected(row(null, "", null, "0"), row(null, "F-1", "2027-01-26", "1.001")).getMessage());
        verifyNoInteractions(users, permissions);
    }
}
