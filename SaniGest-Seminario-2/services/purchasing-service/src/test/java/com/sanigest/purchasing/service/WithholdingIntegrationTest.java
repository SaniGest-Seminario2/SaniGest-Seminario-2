package com.sanigest.purchasing.service;

import static com.sanigest.purchasing.support.PurchaseCommands.ACCOUNT;
import static com.sanigest.purchasing.support.PurchaseCommands.PAID;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.purchasing.config.PostgreSqlTestConfig;
import com.sanigest.purchasing.dtos.command.CashPayment;
import com.sanigest.purchasing.dtos.command.CreatePurchaseCommand;
import com.sanigest.purchasing.dtos.command.ExpenseCommand;
import com.sanigest.purchasing.dtos.command.PurchaseCommand;
import com.sanigest.purchasing.dtos.command.RegisterSupplierNoteCommand;
import com.sanigest.purchasing.dtos.command.RegisterSupplierPaymentCommand;
import com.sanigest.purchasing.dtos.command.WithholdingCommand;
import com.sanigest.purchasing.dtos.result.SupplierPaymentResult;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.entity.Supplier;
import com.sanigest.purchasing.entity.embeddable.AddedTaxes;
import com.sanigest.purchasing.enums.category.ExpenseCategory;
import com.sanigest.purchasing.enums.category.WithholdingConcept;
import com.sanigest.purchasing.enums.status.PaymentStatus;
import com.sanigest.purchasing.enums.status.PurchaseStatus;
import com.sanigest.purchasing.enums.type.PaymentCondition;
import com.sanigest.purchasing.enums.type.PurchaseType;
import com.sanigest.purchasing.enums.type.ReceiptType;
import com.sanigest.purchasing.enums.type.SupplierNoteKind;
import com.sanigest.purchasing.enums.type.SupplierPaymentMethod;
import com.sanigest.purchasing.repository.PurchaseRepository;
import com.sanigest.purchasing.repository.SupplierNoteRepository;
import com.sanigest.purchasing.repository.SupplierPaymentRepository;
import com.sanigest.purchasing.repository.SupplierRepository;
import com.sanigest.purchasing.repository.WithholdingRateRepository;
import com.sanigest.purchasing.support.SupplierCommands;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

/** Withholdings from suppliers in a real PostgreSQL, with the rates of the Flyway migrations. */
@SpringBootTest(properties = {
    "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1/realms/sanigest",
    "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://127.0.0.1:1/realms/sanigest/protocol/openid-connect/certs"
})
@Import(PostgreSqlTestConfig.class)
class WithholdingIntegrationTest {

    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");
    private static final LocalDate DOCUMENT = LocalDate.parse("2026-06-15");
    private static final LocalDate BEFORE_REFORM = LocalDate.parse("2026-06-30");
    private static final LocalDate AFTER_REFORM = LocalDate.parse("2026-07-01");
    private static final LocalDate TODAY = LocalDate.parse("2026-12-01");
    private static final String PAPER = "B0100000001";
    private static final String ELECTRONIC = "E310000000001";
    private static final String COMPANY = "101000001";
    private static final String PERSON = "00100000001";

    @Autowired private PurchaseService purchases;
    @Autowired private PayableService payables;
    @Autowired private SupplierNoteService notes;
    @Autowired private WithholdingRateRepository rates;
    @Autowired private PurchaseRepository purchaseRepository;
    @Autowired private SupplierPaymentRepository paymentRepository;
    @Autowired private SupplierNoteRepository noteRepository;
    @Autowired private SupplierRepository suppliers;
    @Autowired private JdbcTemplate jdbc;

    @BeforeEach
    @AfterEach
    void reset() {
        noteRepository.deleteAll();
        paymentRepository.deleteAll();
        purchaseRepository.deleteAll();
        suppliers.deleteAll();
        for (var table : List.of("purchase_sequences", "supplier_payment_sequences", "supplier_note_sequences")) {
            jdbc.update("DELETE FROM " + table);
        }
        jdbc.update("TRUNCATE outbox_events");
    }

    /** Fees of 1,000.00 + 180.00 of ITBIS. */
    private PurchaseCommand fees(String taxId, String ncf, PaymentCondition condition, CashPayment cash,
            WithholdingCommand withholding) {
        UUID supplier = suppliers.save(Supplier.create(SupplierCommands.cash(10, taxId), ACTOR)).getId();
        return new PurchaseCommand(10, PurchaseType.EXPENSE, supplier, DOCUMENT, null, ReceiptType.CREDITO_FISCAL, ncf,
            condition, condition == PaymentCondition.CREDIT ? DOCUMENT.plusDays(30) : null, null,
            PurchaseStatus.REGISTERED, List.of(), null, null, null,
            new ExpenseCommand(ExpenseCategory.PROFESSIONAL_SERVICES, "Asesoría", new BigDecimal("1000.00"),
                new BigDecimal("18")), cash, null, null, withholding, null, null);
    }

    private Purchase credit(String taxId, String ncf) {
        return create(fees(taxId, ncf, PaymentCondition.CREDIT, null, WithholdingCommand.NONE));
    }

    private Purchase create(PurchaseCommand values) {
        return purchases.create(new CreatePurchaseCommand(values, UUID.randomUUID()), Map.of(), ACTOR);
    }

    private SupplierPaymentResult pay(Purchase purchase, String amount, LocalDate date,
        WithholdingCommand withholding) {
        long version = purchases.get(10, purchase.getId()).getVersion();
        return payables.register(new RegisterSupplierPaymentCommand(10, purchase.getId(), new BigDecimal(amount), date,
            SupplierPaymentMethod.CASH, ACCOUNT, null, null, version, UUID.randomUUID(), withholding),
            EnumSet.allOf(PurchaseType.class), ACTOR, "Ana", TODAY);
    }

    private static WithholdingCommand both(String isrBase, String itbisBase) {
        return new WithholdingCommand(WithholdingConcept.ISR_FEES, new BigDecimal(isrBase),
            WithholdingConcept.ITBIS_INDIVIDUAL, new BigDecimal(itbisBase));
    }

    private static WithholdingCommand itbis(WithholdingConcept concept) {
        return new WithholdingCommand(null, null, concept, new BigDecimal("180.00"));
    }

    private String movedAmount() {
        return jdbc.queryForObject("SELECT payload::jsonb #>> '{data,amount}' FROM outbox_events "
            + "WHERE event_type = 'purchasing.supplier-payment.registered'", String.class);
    }

    /** What was withheld and what the debt goes down. */
    private String withheldInEvent() {
        return jdbc.queryForObject("SELECT concat(payload::jsonb #>> '{data,isrWithheld}', ' + ', "
            + "payload::jsonb #>> '{data,itbisWithheld}', ' of ', payload::jsonb #>> '{data,gross}') FROM outbox_events "
            + "WHERE event_type = 'purchasing.supplier-payment.registered'", String.class);
    }

    private static void rejects(String detail, org.junit.jupiter.api.function.Executable action) {
        assertEquals(detail, assertThrows(ServiceException.class, action).getMessage());
    }

    @Test
    void theInvoiceIsSettledButTheSupplierReceivesLess() {
        var purchase = credit(PERSON, PAPER);

        var result = pay(purchase, "1180.00", AFTER_REFORM, both("1000.00", "180.00"));

        assertEquals(PaymentStatus.PAID, result.purchase().getPaymentStatus());
        assertEquals(new BigDecimal("150.00"), result.payment().getWithholding().getIsrAmount());
        assertEquals(new BigDecimal("180.00"), result.payment().getWithholding().getItbisAmount());
        assertEquals(new BigDecimal("850.00"), result.payment().getPaidOut());
        assertEquals(new BigDecimal("150.00"), result.purchase().getIsrWithheld());
        assertEquals(new BigDecimal("180.00"), result.purchase().getItbisWithheld());
        assertEquals("850.00", movedAmount());
        assertEquals("150.00 + 180.00 of 1180.00", withheldInEvent());
        assertEquals(0, result.withholdable().isrBase().signum());
    }

    /** The payment's date rules, not the invoice's: it is from June 15 and the rate changed on July 1. */
    @Test
    void theRateIsTheOneOfThePaymentDate() {
        var purchase = credit(PERSON, PAPER);
        var first = pay(purchase, "590.00", BEFORE_REFORM, both("500.00", "90.00"));
        assertEquals(new BigDecimal("50.00"), first.payment().getWithholding().getIsrAmount());
        assertEquals(new BigDecimal("500.00"), first.withholdable().isrBase());
        assertEquals(WithholdingConcept.ISR_FEES, first.withholdable().isrConcept());

        var second = pay(purchase, "590.00", AFTER_REFORM, both("500.00", "90.00"));
        assertEquals(new BigDecimal("75.00"), second.payment().getWithholding().getIsrAmount());
        assertEquals(new BigDecimal("125.00"), second.purchase().getIsrWithheld());
    }

    @Test
    void basesAndConceptStayWithinTheInvoice() {
        var purchase = credit(PERSON, PAPER);
        rejects("withholding.isrBase: withholdingServicesLeft(amount=1000.00); withholding.itbisBase: withholdingItbisLeft(amount=180.00)",
            () -> pay(purchase, "1180.00", AFTER_REFORM, both("1000.01", "180.01")));
        rejects("amount: withheldNotUnderPayment",
            () -> pay(purchase, "100.00", AFTER_REFORM, both("1000.00", "180.00")));

        pay(purchase, "590.00", AFTER_REFORM, both("500.00", "90.00"));
        rejects("withholding.isrConcept: withholdingOneConcept",
            () -> pay(purchase, "590.00", AFTER_REFORM, new WithholdingCommand(WithholdingConcept.ISR_TECHNICAL,
                new BigDecimal("500.00"), null, null)));
    }

    /** Norma 02-2026: company + e-CF + payment from September 16. If any of the three is missing, it is withheld. */
    @Test
    void companiesWithElectronicInvoicesAreExemptSinceTheRuling() {
        var exempt = itbis(WithholdingConcept.ITBIS_PROFESSIONAL);
        var date = LocalDate.parse("2026-09-16");
        rejects("withholding.itbisConcept: withholdingElectronic",
            () -> pay(credit(COMPANY, ELECTRONIC), "1180.00", date, exempt));
        reset();
        assertEquals(new BigDecimal("54.00"), pay(credit(COMPANY, ELECTRONIC), "1180.00", date.minusDays(1), exempt)
            .purchase().getItbisWithheld());
        reset();
        assertEquals(new BigDecimal("54.00"), pay(credit(COMPANY, PAPER), "1180.00", date, exempt)
            .purchase().getItbisWithheld());
        reset();
        assertEquals(new BigDecimal("180.00"), pay(credit(PERSON, ELECTRONIC), "1180.00", date,
            itbis(WithholdingConcept.ITBIS_INDIVIDUAL)).purchase().getItbisWithheld());
    }

    @Test
    void aCashPurchaseWithholdsWhenRegistered() {
        var purchase = create(fees(PERSON, PAPER, PaymentCondition.CASH, PAID, both("1000.00", "180.00")));
        var stored = purchases.get(10, purchase.getId());
        assertEquals(new BigDecimal("100.00"), stored.getIsrWithheld());
        assertEquals(new BigDecimal("180.00"), stored.getItbisWithheld());
        assertEquals("900.00", movedAmount());
        assertEquals("100.00 + 180.00 of 1180.00", withheldInEvent());
    }

    /** They were paid 850.00 of an invoice of 1,180.00: when it is voided they cannot return more than that. */
    @Test
    void theSupplierNeverReturnsWhatItDidNotReceive() {
        var purchase = credit(PERSON, PAPER);
        var version = pay(purchase, "1180.00", AFTER_REFORM, both("1000.00", "180.00")).purchase().getVersion();
        var note = notes.register(new RegisterSupplierNoteCommand(10, purchase.getId(), version, SupplierNoteKind.CREDIT,
            "B0400000001", AFTER_REFORM, "Servicio no prestado", BigDecimal.ZERO, new BigDecimal("1000.00"),
            new BigDecimal("180.00"), AddedTaxes.NONE, List.of(), PAID, UUID.randomUUID(), null, false), ACTOR, "Ana", TODAY);
        assertEquals(new BigDecimal("850.00"), note.getSettled());
    }

    @Test
    void withoutWithholdingNothingChanges() {
        var result = pay(credit(PERSON, PAPER), "1180.00", AFTER_REFORM, WithholdingCommand.NONE);
        assertEquals(new BigDecimal("1180.00"), result.payment().getPaidOut());
        assertNull(result.withholdable().isrConcept());
        assertEquals(new BigDecimal("1000.00"), result.withholdable().isrBase());
    }

    @Test
    void everyConceptHasARateToday() {
        for (var concept : WithholdingConcept.values()) {
            assertEquals(true, rates.findInForce(concept, TODAY).isPresent(), concept.name());
        }
    }
}
