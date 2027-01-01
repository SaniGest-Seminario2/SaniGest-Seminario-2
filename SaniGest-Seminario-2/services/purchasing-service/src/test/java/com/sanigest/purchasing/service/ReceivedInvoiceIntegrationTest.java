package com.sanigest.purchasing.service;

import static com.sanigest.purchasing.support.SupplierCommands.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.purchasing.client.provider.ElectronicReception;
import com.sanigest.purchasing.client.provider.ReceivedInvoiceProvider;
import com.sanigest.purchasing.client.provider.SimulatedReceivedInvoiceProvider;
import com.sanigest.purchasing.config.PostgreSqlTestConfig;
import com.sanigest.purchasing.dtos.command.CreatePurchaseCommand;
import com.sanigest.purchasing.dtos.command.PurchaseCommand;
import com.sanigest.purchasing.dtos.query.ReceivedInvoiceQuery;
import com.sanigest.purchasing.dtos.view.ReceivedInvoiceView;
import com.sanigest.purchasing.entity.ReceivedInvoice;
import com.sanigest.purchasing.entity.embeddable.AddedTaxes;
import com.sanigest.purchasing.enums.status.PurchaseStatus;
import com.sanigest.purchasing.enums.status.ReceivedInvoiceStatus;
import com.sanigest.purchasing.enums.type.SimulatedInvoiceKind;
import com.sanigest.purchasing.repository.PurchaseRepository;
import com.sanigest.purchasing.repository.ReceivedInvoiceRepository;
import com.sanigest.purchasing.repository.SupplierRepository;
import com.sanigest.purchasing.support.PurchaseCommands;
import com.sanigest.purchasing.worker.ReceivedInvoiceResponder;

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

/** Received invoices on a real PostgreSQL: arrival, response, sending and relation to supplier and purchase. */
@SpringBootTest(properties = {
    "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1/realms/sanigest",
    "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://127.0.0.1:1/realms/sanigest/protocol/openid-connect/certs"
})
@Import(PostgreSqlTestConfig.class)
class ReceivedInvoiceIntegrationTest {

    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 20);

    @Autowired private ReceivedInvoiceService service;
    @Autowired private ReceivedInvoiceResponder responder;
    @Autowired private ReceivedInvoiceRepository repository;
    @Autowired private SupplierService suppliers;
    @Autowired private SupplierRepository supplierRepository;
    @Autowired private PurchaseService purchases;
    @Autowired private PurchaseRepository purchaseRepository;
    @Autowired private JdbcTemplate jdbc;

    @BeforeEach
    void clean() {
        repository.deleteAll();
        purchaseRepository.deleteAll();
        supplierRepository.deleteAll();
    }

    private ReceivedInvoiceView received(long companyId) {
        return service.receive(companyId,
            SimulatedReceivedInvoiceProvider.buildInvoice(SimulatedInvoiceKind.SUPPLIES, RNC, "Distribuidora Sol SRL",
                TODAY));
    }

    private List<ReceivedInvoiceView> list(String text, ReceivedInvoiceStatus status) {
        return service.list(new ReceivedInvoiceQuery(10, 0, 20, text, status),
            receivedInvoiceView -> receivedInvoiceView).items();
    }

    private String register(UUID supplierId, String ncf, PurchaseStatus status) {
        var command = PurchaseCommands.expense(10, supplierId, status);
        return purchases.create(new CreatePurchaseCommand(new PurchaseCommand(10, command.type(), supplierId,
            command.documentDate(),
            null, command.receiptType(), ncf, command.paymentCondition(), null, null, status, List.of(), null, null,
            null, command.expense(),
            command.cashPayment(), null, null), UUID.randomUUID()), Map.of(), ACTOR).getNumber();
    }

    @Test
    void theSameInvoiceArrivesOnceWithItsAmountsAndLines() {
        var document = SimulatedReceivedInvoiceProvider.fromUnknownIssuer(SimulatedInvoiceKind.SUPPLIES, TODAY);
        var first = service.receive(10, document);
        assertEquals(first.invoice().getId(), service.receive(10, document).invoice().getId());
        assertNotEquals(first.invoice().getId(), service.receive(11, document).invoice().getId());

        var stored = service.get(10, first.invoice().getId());
        assertEquals(ReceivedInvoiceStatus.PENDING, stored.invoice().getStatus());
        // 5 x 285.00 + 3450.00 - 5 %, with 18 % ITBIS.
        assertEquals(new BigDecimal("5548.95"), stored.invoice().getTotal());
        assertEquals(2, stored.invoice().getLines().size());
        assertEquals("Resma de papel bond 8 1/2 x 11", stored.invoice().getLines().getFirst().getDescription());
        assertNull(stored.supplierId());
        assertNull(stored.purchase());
        // The made-up issuer has a valid RNC: it can be registered.
        assertDoesNotThrow(() -> suppliers.create(cash(10, document.issuerTaxId()), ACTOR));
        assertNotNull(service.get(10, first.invoice().getId()).supplierId());
    }

    @Test
    void theTaxesOfTheDocumentAreStoredByColumnOfThe606() {
        // 6 x 850.00 with ITBIS and a 10 % tip; 7,350.00 with ITBIS, 10 % selective tax and 2 % CDT.
        assertTaxes(SimulatedInvoiceKind.RESTAURANT, "0.00", "0.00", "510.00", "6528.00");
        assertTaxes(SimulatedInvoiceKind.TELECOM, "735.00", "147.00", "0.00", "9555.00");
        var id = received(10).invoice().getId();
        jdbc.update("UPDATE received_invoices SET selective_tax = NULL, other_taxes = NULL, legal_tip = NULL");
        assertEquals(AddedTaxes.NONE, service.get(10, id).invoice().getTaxes());
    }

    private void assertTaxes(SimulatedInvoiceKind kind, String selective, String other, String tip, String total) {
        var id = service.receive(10, SimulatedReceivedInvoiceProvider.fromUnknownIssuer(kind, TODAY)).invoice().getId();
        var stored = service.get(10, id).invoice();
        assertEquals(new AddedTaxes(new BigDecimal(selective), new BigDecimal(other), new BigDecimal(tip)),
            stored.getTaxes());
        assertEquals(new BigDecimal(total), stored.getTotal());
    }

    @Test
    void recognizesTheSupplierAndThePurchaseEvenIfItWasRegisteredByHand() {
        var supplier = suppliers.create(cash(10, RNC), ACTOR).getId();
        var other = suppliers.create(cash(10, CEDULA), ACTOR).getId();
        var invoice = received(10).invoice();
        // The same number, from another supplier, is not this invoice.
        register(other, invoice.getNcf(), PurchaseStatus.REGISTERED);
        assertEquals(supplier, list("", null).getFirst().supplierId());
        assertNull(list("", null).getFirst().purchase());

        String number = register(supplier, invoice.getNcf(), PurchaseStatus.DRAFT);
        assertEquals(number, list("", null).getFirst().purchase().number());
        assertEquals(number, service.get(10, invoice.getId()).purchase().number());

        var exception = assertThrows(ServiceException.class,
            () -> service.respond(10, invoice.getId(), "No es mía", ACTOR, "Ana"));
        assertEquals(ErrorCode.INVALID_ARGUMENT, exception.getCode());
        assertTrue(exception.getMessage().contains(number));
        assertEquals(ReceivedInvoiceStatus.APPROVED,
            service.respond(10, invoice.getId(), null, ACTOR, "Ana").invoice().getStatus());
    }

    @Test
    void answersOnceAndTellsTheIssuer() {
        var id = received(10).invoice().getId();
        responder.sendDue();
        assertNull(service.get(10, id).invoice().getResponseSentAt());

        var rejected = service.respond(10, id, "Mercancía no recibida", ACTOR, "Ana").invoice();
        assertEquals(ReceivedInvoiceStatus.REJECTED, rejected.getStatus());
        assertEquals("Mercancía no recibida", rejected.getReason());
        assertEquals(ErrorCode.ALREADY_EXISTS,
            assertThrows(ServiceException.class, () -> service.respond(10, id, null, ACTOR, "Ana")).getCode());

        // The invoicing provider does not respond: it is retried later.
        var down = new ReceivedInvoiceProvider() {
            @Override
            public void respond(ReceivedInvoice invoice) {
                throw new IllegalStateException("no response");
            }
        };
        new ReceivedInvoiceResponder(service, new ElectronicReception(down)).sendDue();
        assertNull(service.get(10, id).invoice().getResponseSentAt());
        assertTrue(service.dueResponses(10).isEmpty());

        jdbc.update("UPDATE received_invoices SET next_attempt_at = now() - interval '1 minute'");
        responder.sendDue();
        var sent = service.get(10, id).invoice();
        assertNotNull(sent.getResponseSentAt());
        assertNull(sent.getNextAttemptAt());
    }

    @Test
    void filtersByCompanyStatusAndText() {
        var mine = received(10).invoice();
        var unknown = service.receive(10,
            SimulatedReceivedInvoiceProvider.fromUnknownIssuer(SimulatedInvoiceKind.SUPPLIES, TODAY)).invoice();
        var foreign = received(11).invoice();
        service.respond(10, unknown.getId(), null, ACTOR, "Ana");

        assertEquals(2, list("", null).size());
        assertEquals(List.of(mine.getId()), ids(list("", ReceivedInvoiceStatus.PENDING)));
        assertEquals(List.of(mine.getId()), ids(list("SÓL srl", null)));
        assertEquals(List.of(unknown.getId()), ids(list(unknown.getNcf().toLowerCase(), null)));
        assertEquals(List.of(mine.getId()), ids(list(RNC, null)));
        for (var call : List.<Runnable>of(() -> service.get(10, foreign.getId()),
                () -> service.respond(10, foreign.getId(), null, ACTOR, "Ana"))) {
            assertEquals(ErrorCode.NOT_FOUND, assertThrows(ServiceException.class, call::run).getCode());
        }
    }

    private static List<UUID> ids(List<ReceivedInvoiceView> views) {
        return views.stream().map(receivedInvoiceView -> receivedInvoiceView.invoice().getId()).toList();
    }
}
