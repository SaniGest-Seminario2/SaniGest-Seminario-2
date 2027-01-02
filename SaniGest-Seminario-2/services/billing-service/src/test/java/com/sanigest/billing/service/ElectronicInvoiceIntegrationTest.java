package com.sanigest.billing.service;

import static com.sanigest.billing.support.Invoices.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.billing.config.PostgreSqlTestConfig;
import com.sanigest.billing.dtos.command.CreateInvoiceCommand;
import com.sanigest.billing.dtos.command.InvoiceCommand;
import com.sanigest.billing.dtos.integration.InvoiceCustomer;
import com.sanigest.billing.dtos.integration.SalePrice;
import com.sanigest.billing.dtos.integration.InvoiceIssuer;
import com.sanigest.billing.dtos.integration.InvoiceMailing;
import com.sanigest.billing.dtos.integration.InvoiceSender;
import com.sanigest.billing.entity.ElectronicInvoice;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.enums.status.ElectronicStatus;
import com.sanigest.billing.enums.status.InvoiceStatus;
import com.sanigest.billing.enums.status.SimulatedResult;
import com.sanigest.billing.enums.type.InvoiceReceiptType;
import com.sanigest.billing.enums.type.PaymentCondition;
import com.sanigest.billing.repository.ElectronicSimulationRepository;
import com.sanigest.billing.repository.InvoiceRepository;
import com.sanigest.billing.repository.sequence.NcfSequence;
import com.sanigest.billing.support.Invoices;
import com.sanigest.billing.worker.ElectronicInvoiceSender;
import com.sanigest.contract.billing.event.InvoiceIssuedEvent;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import tools.jackson.databind.json.JsonMapper;

/** Issue, submission, rejection and resending with the simulated provider and a real PostgreSQL. */
@SpringBootTest(properties = {
    "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1/realms/sanigest",
    "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://127.0.0.1:1/realms/sanigest/protocol/openid-connect/certs"
})
@Import(PostgreSqlTestConfig.class)
class ElectronicInvoiceIntegrationTest {

    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");
    private static final String ISSUER = "131000009";
    private static final InvoiceMailing MAILING = new InvoiceMailing("compras@duarte.example",
        new InvoiceSender("Ferretería Central", "ventas@central.example", true, "Gracias"));

    @Autowired private InvoiceService service;
    @Autowired private ElectronicInvoiceService electronic;
    @Autowired private ElectronicInvoiceSender sender;
    @Autowired private ElectronicSimulationRepository simulation;
    @Autowired private NcfSequence sequences;
    @Autowired private InvoiceRepository repository;
    @Autowired private JdbcTemplate jdbc;

    @BeforeEach
    void clean() {
        Invoices.insertAccounts(jdbc);
        jdbc.update("DELETE FROM invoice_payments");
        jdbc.update("DELETE FROM electronic_simulations");
        repository.deleteAll();
        for (var table : List.of("invoice_sequences", "ncf_sequences", "invoice_usage", "outbox_events")) {
            jdbc.update("DELETE FROM " + table);
        }
        NcfRanges.load(jdbc);
    }

    private Invoice issue(InvoiceCommand values, InvoiceCustomer customer) {
        return service.create(new CreateInvoiceCommand(values, UUID.randomUUID(), 0,
            new InvoiceIssuer("Ferretería Central", ISSUER, true)), customer, ITEMS, ACTOR, MAILING);
    }

    private Invoice issue() {
        return issue(invoice(10, InvoiceStatus.ISSUED, InvoiceReceiptType.CREDITO_FISCAL, PaymentCondition.CASH), WITH_TAX_ID);
    }

    private ElectronicInvoice state(Invoice invoice) {
        return electronic.find(List.of(invoice.getId())).get(invoice.getId());
    }

    private int mails() {
        return jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE topic = ?", Integer.class,
            InvoiceIssuedEvent.DEFAULT_TOPIC);
    }

    private void dueNow() {
        jdbc.update("UPDATE electronic_invoices SET next_attempt_at = now() - interval '1 minute' WHERE next_attempt_at IS NOT NULL");
    }

    @Test
    void acceptedOnceSentAndTheEmailWaitsForIt() {
        sequences.setRange(10, "E31", 100, 200, LocalDate.parse("2027-12-31"));
        var invoice = issue();
        assertEquals("E310000000100", invoice.getNcf());
        assertEquals(ElectronicStatus.PENDING, state(invoice).getStatus());
        assertEquals(0, mails());

        sender.sendDue();
        sender.sendDue();

        var sent = state(invoice);
        assertEquals(ElectronicStatus.ACCEPTED, sent.getStatus());
        assertTrue(sent.isSimulated());
        assertEquals(6, sent.getSecurityCode().length());
        assertTrue(sent.getQrUrl().contains("ENCF=E310000000100"));
        assertNull(sent.getNextAttemptAt());
        assertEquals(1, mails());
        var mail = JsonMapper.builder().build().readValue(jdbc.queryForObject(
            "SELECT payload::text FROM outbox_events WHERE topic = ?", String.class, InvoiceIssuedEvent.DEFAULT_TOPIC),
            InvoiceIssuedEvent.class).data();
        assertEquals(ISSUER, mail.companyTaxId());
        // The signature carries the nanoseconds that PostgreSQL rounds: it is compared separately.
        assertNotNull(mail.electronic().signedAt());
        assertEquals(new InvoiceIssuedEvent.Electronic(sent.getSecurityCode(), sent.getQrUrl(),
            mail.electronic().signedAt(), true), mail.electronic());
    }

    @Test
    void anElectronicInvoiceNeedsAnAuthorizedRangeAndATraditionalOneDoesNot() {
        var exception = assertThrows(ServiceException.class, this::issue);
        assertEquals(ErrorCode.INVALID_ARGUMENT, exception.getCode());
        assertTrue(exception.getMessage().startsWith("receiptType: rangeRequired("), exception.getMessage());
        assertEquals(0, repository.count());

        var traditional = service.create(new CreateInvoiceCommand(cash(10, InvoiceStatus.ISSUED), UUID.randomUUID()),
            WITH_TAX_ID, ITEMS, ACTOR);
        assertEquals("B0200000001", traditional.getNcf());
        assertNull(state(traditional));
    }

    @Test
    void aRejectedInvoiceIsResentWithAnotherNumberAndTheCurrentCustomer() {
        sequences.setRange(10, "E31", 1, 50, null);
        simulation.set(10, SimulatedResult.REJECTED);
        var invoice = issue();
        sender.sendDue();
        assertEquals(ElectronicStatus.REJECTED, state(invoice).getStatus());
        assertNotNull(state(invoice).getMessage());
        assertEquals(0, mails());

        simulation.set(10, SimulatedResult.ACCEPTED);
        var fixed = new InvoiceCustomer(CUSTOMER, "Duarte Comercial SRL", "131000002", true);
        var resent = service.resend(10, invoice.getId(), fixed, ACTOR);
        assertEquals("E310000000002", resent.getNcf());
        assertEquals("131000002", resent.getCustomerTaxId());
        assertEquals(invoice.getNumber(), resent.getNumber());
        sender.sendDue();

        assertEquals(ElectronicStatus.ACCEPTED, state(invoice).getStatus());
        assertEquals("E310000000001", state(invoice).getRejectedNcfs());
        assertEquals(1, mails());
        assertEquals(1, service.issuedThisMonth(10));
        var again = assertThrows(ServiceException.class, () -> service.resend(10, invoice.getId(), fixed, ACTOR));
        assertEquals(ErrorCode.ALREADY_EXISTS, again.getCode());
        assertThrows(ServiceException.class, () -> service.resend(11, invoice.getId(), fixed, ACTOR));
    }

    @Test
    void withoutAnswerItIsRetriedLaterAndInProcessIsChecked() {
        sequences.setRange(10, "E31", 1, 50, null);
        simulation.set(10, SimulatedResult.UNAVAILABLE);
        var invoice = issue();
        sender.sendDue();
        assertEquals(ElectronicStatus.PENDING, state(invoice).getStatus());
        assertEquals(ElectronicInvoiceService.NOT_RESPONDING, state(invoice).getMessage());
        var first = state(invoice).getNextAttemptAt();
        sender.sendDue();
        assertEquals(first, state(invoice).getNextAttemptAt(), "not time to retry yet");

        simulation.set(10, SimulatedResult.IN_PROCESS);
        dueNow();
        sender.sendDue();
        assertEquals(ElectronicStatus.IN_PROCESS, state(invoice).getStatus());
        String code = state(invoice).getSecurityCode();

        simulation.set(10, SimulatedResult.ACCEPTED_CONDITIONAL);
        dueNow();
        sender.sendDue();
        assertEquals(ElectronicStatus.ACCEPTED_CONDITIONAL, state(invoice).getStatus());
        assertEquals(code, state(invoice).getSecurityCode());
        assertNotNull(state(invoice).getMessage());
        assertEquals(1, mails());
    }

    @Test
    void aRangeCanBeCorrectedButNeverRepeatsANumber() {
        sequences.setRange(10, "E31", 1000, 2000, null);
        sequences.setRange(10, "E31", 5, 6, null);
        issue();
        issue();
        assertThrows(ServiceException.class, this::issue);

        var used = assertThrows(ServiceException.class, () -> sequences.setRange(10, "E31", 6, 100, null));
        assertEquals("from: rangeAlreadyUsed(number=6)", used.getMessage());
        sequences.setRange(10, "E31", 7, 100, null);
        assertEquals("E310000000007", issue().getNcf());

        var fiscalSequence = sequences.list(10).get(5);
        assertEquals("E31", fiscalSequence.series());
        assertEquals(8, fiscalSequence.next());
        assertEquals(100, fiscalSequence.rangeEnd());
        assertEquals(1, sequences.list(11).get(5).next());
    }

    @Test
    void aLargeSaleToAFinalConsumerRequiresTheBuyer() {
        sequences.setRange(10, "E32", 1, 50, null);
        var large = cash(10, InvoiceStatus.ISSUED).withUnitPrices(
            Map.of(PRODUCT, SalePrice.own(new BigDecimal("150000")), SERVICE, SalePrice.own(new BigDecimal("500"))));
        var exception = assertThrows(ServiceException.class, () -> issue(large, WITHOUT_TAX_ID));
        assertTrue(exception.getMessage().startsWith("customerId: "), exception.getMessage());
        assertEquals("E320000000001", issue(large, WITH_TAX_ID).getNcf());
        assertEquals("E320000000002", issue(cash(10, InvoiceStatus.ISSUED), WITHOUT_TAX_ID).getNcf());
    }
}
