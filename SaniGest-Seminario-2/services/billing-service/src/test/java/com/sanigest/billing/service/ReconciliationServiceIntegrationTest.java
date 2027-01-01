package com.sanigest.billing.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sanigest.billing.config.PostgreSqlTestConfig;
import com.sanigest.billing.dtos.command.RegisterMovementCommand;
import com.sanigest.billing.dtos.command.SaveMoneyAccountCommand;
import com.sanigest.billing.dtos.command.StatementRow;
import com.sanigest.billing.dtos.command.VoidMovementCommand;
import com.sanigest.billing.dtos.result.ImportResult;
import com.sanigest.billing.dtos.view.Reconciliation;
import com.sanigest.billing.dtos.view.ReconciliationPeriod;
import com.sanigest.billing.entity.Movement;
import com.sanigest.billing.enums.category.MovementCategory;
import com.sanigest.billing.enums.type.MoneyAccountType;
import com.sanigest.billing.enums.type.MovementType;
import com.sanigest.billing.enums.type.PaymentMethod;
import com.sanigest.billing.exceptions.MoneyAccountErrors;
import com.sanigest.billing.exceptions.MovementErrors;
import com.sanigest.billing.exceptions.ReconciliationErrors;
import com.sanigest.billing.repository.InvoiceRepository;
import com.sanigest.billing.repository.PaymentRepository;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

/** Bank reconciliation on a real PostgreSQL, with the schema of the Flyway migrations. */
@SpringBootTest(properties = {
    "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1/realms/sanigest",
    "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://127.0.0.1:1/realms/sanigest/protocol/openid-connect/certs"
})
@Import(PostgreSqlTestConfig.class)
class ReconciliationServiceIntegrationTest {

    private static final UUID ACTOR = UUID.randomUUID();
    private static final LocalDate TODAY = LocalDate.parse("2027-01-25");

    @Autowired private ReconciliationService service;
    @Autowired private MovementService movements;
    @Autowired private MoneyAccountService accounts;
    @Autowired private PaymentRepository payments;
    @Autowired private InvoiceRepository invoices;
    @Autowired private JdbcTemplate jdbc;

    private UUID bank;
    private UUID otherBank;

    @BeforeEach
    void setUp() {
        clean();
        bank = account("Banco Popular");
        otherBank = account("Banco BHD");
    }

    @AfterEach
    void clean() {
        // Other tests leave collections and invoices that point to accounts.
        payments.deleteAll();
        invoices.deleteAll();
        for (String table : List.of("reconciled_movements", "bank_statement_lines", "manual_movements", "supplier_payment_movements",
                "money_accounts", "movement_sequences")) {
            jdbc.update("DELETE FROM " + table);
        }
    }

    private UUID account(String name) {
        return accounts.create(new SaveMoneyAccountCommand(10, null, name, MoneyAccountType.BANK, true), ACTOR).getId();
    }

    private static StatementRow row(String date, String description, String amount, int occurrence) {
        return new StatementRow(LocalDate.parse(date), description, "", new BigDecimal(amount), occurrence);
    }

    private ImportResult load(StatementRow... rows) {
        return service.importAll(10, bank, List.of(rows), ACTOR, false);
    }

    private Movement register(MovementType type, String amount, String date) {
        boolean transfer = type == MovementType.INTERNAL_TRANSFER;
        MovementCategory category = transfer ? null : type == MovementType.INCOME ? MovementCategory.OTHER_INCOME : MovementCategory.BANK_FEES;
        return movements.register(new RegisterMovementCommand(10, type, LocalDate.parse(date), category, null, "Movimiento",
            transfer ? null : PaymentMethod.CARD, bank, transfer ? otherBank : null, null, null, new BigDecimal(amount), null,
            UUID.randomUUID()), ACTOR, "Carla", TODAY);
    }

    private ReconciliationPeriod january(UUID account) {
        return new ReconciliationPeriod(10, account, LocalDate.parse("2027-01-01"), LocalDate.parse("2027-01-31"));
    }

    private Reconciliation get(Boolean onlyReconciled) {
        return service.get(january(bank), onlyReconciled, 0, 20);
    }

    private UUID lineId(String description) {
        return get(null).lines().items().stream().filter(line -> line.line().getDescription().equals(description))
            .findFirst()
            .orElseThrow().line().getId();
    }

    private Reconciliation.Line reconcile(String description, Movement... chosen) {
        return service.reconcile(10, bank, lineId(description), ids(chosen), "Ana");
    }

    private static Set<UUID> ids(Movement... chosen) {
        return Set.copyOf(List.of(chosen).stream().map(Movement::getId).toList());
    }

    private static void fails(ErrorCode code, String message, Executable action) {
        var exception = assertThrows(ServiceException.class, action);
        assertEquals(code, exception.getCode());
        assertEquals(message, exception.getMessage());
    }

    @Test
    void importingTheSameOrAnOverlappingStatementDoesNotDuplicate() {
        var fee = row("2027-01-10", "Comisión", "-25.00", 1);
        var secondFee = row("2027-01-10", "Comisión", "-25.00", 2);
        assertEquals(new ImportResult(1, List.of()), service.importAll(10, bank, List.of(fee), ACTOR, true));
        assertEquals(0, get(null).summary().lines());

        assertEquals(new ImportResult(1, List.of()), load(fee));
        assertEquals(new ImportResult(2, List.of(0)), load(fee, secondFee, row("2027-01-11", "Depósito", "100.00", 1)));
        assertEquals(3, get(null).summary().lines());
        assertEquals(new BigDecimal("50.00"), get(null).summary().statementNet());
        // Another account is another bank statement.
        assertEquals(1, service.importAll(10, otherBank, List.of(fee), ACTOR, false).newCount());
    }

    @Test
    void simultaneousImportsDoNotDuplicate() throws Exception {
        try (var pool = Executors.newFixedThreadPool(4)) {
            Callable<ImportResult> task = () -> load(row("2027-01-10", "Depósito", "100.00", 1));
            int added = 0;
            for (var result : pool.invokeAll(IntStream.range(0, 4).mapToObj(index -> task)
                .toList())) added += result.get().newCount();
            assertEquals(1, added);
        }
    }

    @Test
    void suggestsReconcilesAndUndoes() {
        var income = register(MovementType.INCOME, "100.00", "2027-01-09");
        register(MovementType.EXPENSE, "7.00", "2027-01-12");
        load(row("2027-01-10", "Depósito", "100.00", 1), row("2027-01-11", "Cargo", "-25.00", 1));

        var before = get(null);
        assertEquals(new Reconciliation.Summary(2, 2, 1, 2, new BigDecimal("75.00"), new BigDecimal("93.00")), before.summary());
        assertEquals(new BigDecimal("-18.00"), before.summary().difference());
        assertEquals(List.of("Cargo", "Depósito"),
            before.lines().items().stream().map(statementLine -> statementLine.line().getDescription()).toList());
        assertNull(before.lines().items().getFirst().suggestion());
        assertEquals(income.getId(), before.lines().items().getLast().suggestion().getId());

        assertEquals(1, service.reconcileSuggested(january(bank), "Ana"));
        assertEquals(0, service.reconcileSuggested(january(bank), "Ana"));
        var line = get(true).lines().items().getFirst();
        assertEquals("Ana", line.line().getReconciledByName());
        assertEquals(List.of(income.getId()), line.movements().stream().map(Movement::getId).toList());
        assertNull(line.suggestion());
        assertEquals(List.of("Cargo"),
            get(false).lines().items().stream().map(statementLine -> statementLine.line().getDescription()).toList());
        assertEquals(1, get(null).summary().pendingMovements());

        assertFalse(service.undo(10, bank, line.line().getId()).isReconciled());
        assertFalse(service.undo(10, bank, line.line().getId()).isReconciled());
        assertEquals(before.summary(), get(null).summary());
    }

    @Test
    void aLineCanGroupSeveralMovementsButTheyMustAddUp() {
        var sale = register(MovementType.INCOME, "1000.00", "2027-01-09");
        var fee = register(MovementType.EXPENSE, "20.00", "2027-01-09");
        load(row("2027-01-10", "Liquidación", "980.00", 1), row("2027-01-10", "Otra", "1000.00", 1));

        fails(ErrorCode.INVALID_ARGUMENT, ReconciliationErrors.DIFFERENT_TOTAL, () -> reconcile("Liquidación", sale));
        assertEquals(2, reconcile("Liquidación", sale, fee).movements().size());
        fails(ErrorCode.ALREADY_EXISTS, ReconciliationErrors.ALREADY_RECONCILED, () -> reconcile("Liquidación", sale, fee));
        fails(ErrorCode.ALREADY_EXISTS, ReconciliationErrors.ALREADY_RECONCILED, () -> reconcile("Otra", sale));
        assertEquals(2, get(true).lines().items().getFirst().movements().size());
    }

    @Test
    void aTransferIsReconciledOnceInEachBankWithOppositeSigns() {
        var transfer = register(MovementType.INTERNAL_TRANSFER, "500.00", "2027-01-09");
        load(row("2027-01-09", "Salida", "-500.00", 1));
        service.importAll(10, otherBank, List.of(row("2027-01-09", "Entrada", "500.00", 1)), ACTOR, false);
        assertEquals(1, service.reconcileSuggested(january(bank), "Ana"));
        assertEquals(1, service.get(january(otherBank), null, 0, 20).summary().pendingMovements());
        assertEquals(1, service.reconcileSuggested(january(otherBank), "Ana"));
        assertEquals(transfer.getId(), get(true).lines().items().getFirst().movements().getFirst().getId());
    }

    @Test
    void aReconciledMovementCannotBeVoidedUntilItIsUndone() {
        var income = register(MovementType.INCOME, "100.00", "2027-01-09");
        load(row("2027-01-10", "Depósito", "100.00", 1));
        var line = reconcile("Depósito", income).line().getId();
        Executable voiding = () -> movements.voidMovement(new VoidMovementCommand(10, income.getId(), "Duplicado"), ACTOR, "Ana");
        fails(ErrorCode.INVALID_ARGUMENT, MovementErrors.RECONCILED, voiding);
        service.undo(10, bank, line);
        assertTrue(movements.voidMovement(new VoidMovementCommand(10, income.getId(), "Duplicado"), ACTOR, "Ana").isVoided());
        // Voided: neither proposed nor accepted.
        assertEquals(0, get(null).summary().suggestedLines());
        assertEquals(0, service.pendingMovements(january(bank), "", 0, 20).totalElements());
        fails(ErrorCode.INVALID_ARGUMENT, ReconciliationErrors.UNKNOWN_MOVEMENT, () -> reconcile("Depósito", income));
    }

    @Test
    void searchesPendingMovementsAndDeletesOnlyPendingLines() {
        var income = register(MovementType.INCOME, "100.00", "2027-01-09");
        register(MovementType.EXPENSE, "7.00", "2027-01-12");
        assertEquals(2, service.pendingMovements(january(bank), "", 0, 20).totalElements());
        assertEquals(List.of(income.getId()), service.pendingMovements(january(bank), income.getNumber(), 0, 20).items().stream()
            .map(Movement::getId).toList());
        assertEquals(0, service.pendingMovements(january(bank), "100%", 0, 20).totalElements());
        for (String name : List.of("otros ingresos", "other income")) {
            assertEquals(List.of(income.getId()), service.pendingMovements(january(bank), name, 0, 20).items().stream()
                .map(Movement::getId).toList(), name);
        }

        load(row("2027-01-10", "Depósito", "100.00", 1), row("2027-01-11", "Cargo", "-25.00", 1), row("2026-12-31", "Antes", "5.00", 1));
        reconcile("Depósito", income);
        assertEquals(1, service.deletePending(january(bank)));
        assertEquals(1, get(null).summary().lines());
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM bank_statement_lines", Integer.class));
    }

    @Test
    void rejectsCashAccountsAndWhatBelongsToOthers() {
        var cash = accounts.list(10).stream().filter(moneyAccount -> moneyAccount.getType() == MoneyAccountType.CASH)
            .findFirst()
            .orElseGet(() -> accounts.create(new SaveMoneyAccountCommand(10, null, "Caja", MoneyAccountType.CASH, true), ACTOR));
        fails(ErrorCode.INVALID_ARGUMENT, ReconciliationErrors.CASH_ACCOUNT, () -> service.get(january(cash.getId()), null, 0, 20));
        load(row("2027-01-10", "Depósito", "100.00", 1));
        var line = lineId("Depósito");
        fails(ErrorCode.NOT_FOUND, MoneyAccountErrors.NOT_FOUND, () -> service.undo(11, bank, line));
        fails(ErrorCode.NOT_FOUND, ReconciliationErrors.LINE_NOT_FOUND, () -> service.undo(10, otherBank, line));
        fails(ErrorCode.INVALID_ARGUMENT, ReconciliationErrors.UNKNOWN_MOVEMENT,
            () -> service.reconcile(10, bank, line, Set.of(UUID.randomUUID()), "Ana"));
    }
}
