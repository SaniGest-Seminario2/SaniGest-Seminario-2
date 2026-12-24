package com.sanigest.billing.service;

import static com.sanigest.billing.support.Invoices.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.billing.config.PostgreSqlTestConfig;
import com.sanigest.billing.dtos.CreateInvoiceCommand;
import com.sanigest.billing.dtos.MovementPage;
import com.sanigest.billing.dtos.MovementQuery;
import com.sanigest.billing.dtos.MovementSummary.CategoryTotal;
import com.sanigest.billing.dtos.MovementSummary.DayFlow;
import com.sanigest.billing.dtos.RegisterMovementCommand;
import com.sanigest.billing.dtos.RegisterPaymentCommand;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.entity.Movement;
import com.sanigest.billing.enums.InvoiceReceiptType;
import com.sanigest.billing.enums.InvoiceStatus;
import com.sanigest.billing.enums.MovementAccount;
import com.sanigest.billing.enums.MovementOrigin;
import com.sanigest.billing.enums.MovementType;
import com.sanigest.billing.enums.PaymentCondition;
import com.sanigest.billing.enums.PaymentMethod;
import com.sanigest.billing.messaging.SupplierPaymentConsumer;
import com.sanigest.billing.repository.InvoiceRepository;
import com.sanigest.billing.repository.PaymentRepository;
import com.sanigest.contract.purchasing.event.PurchaseRecordedEvent;
import com.sanigest.contract.purchasing.event.SupplierPaymentRegisteredEvent;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.messaging.kafka.contract.ConsumerOptions;
import com.sanigest.messaging.kafka.contract.IncomingRecord;
import com.sanigest.messaging.kafka.contract.MessagingService;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import tools.jackson.databind.json.JsonMapper;

/** Ingresos y egresos en PostgreSQL real, con db/movements.sql: cobros, pagos recibidos por Kafka y manuales. */
@SpringBootTest(properties = {
    "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1/realms/sanigest",
    "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://127.0.0.1:1/realms/sanigest/protocol/openid-connect/certs"
})
@Import(PostgreSqlTestConfig.class)
class MovementServiceIntegrationTest {

    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");
    private static final LocalDate TODAY = LocalDate.parse("2027-01-25");
    private static final Instant CREATED_AT = Instant.parse("2026-01-20T12:00:00Z");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired private InvoiceService invoices;
    @Autowired private ReceivableService receivables;
    @Autowired private MovementService service;
    @Autowired private SupplierPaymentMovementService supplierPayments;
    @Autowired private InvoiceRepository invoiceRepository;
    @Autowired private PaymentRepository paymentRepository;
    @Autowired private JdbcTemplate jdbc;

    private SupplierPaymentConsumer consumer;

    @BeforeEach
    @AfterEach
    void clean() {
        paymentRepository.deleteAll();
        invoiceRepository.deleteAll();
        for (String table : List.of("manual_movements", "supplier_payment_movements", "rejected_movement_messages",
                "movement_sequences", "invoice_sequences", "ncf_sequences", "payment_sequences")) {
            jdbc.update("DELETE FROM " + table);
        }
        consumer = new SupplierPaymentConsumer(Mockito.mock(MessagingService.class), supplierPayments,
            SupplierPaymentRegisteredEvent.DEFAULT_TOPIC, ConsumerOptions.defaults());
    }

    private static MovementQuery all() {
        return query("", null, null, null, null);
    }

    private static MovementQuery query(String text, LocalDate from, MovementType type, MovementOrigin origin,
            String category) {
        return new MovementQuery(10, 0, 20, text, from, null, type, origin, null, category);
    }

    private MovementPage<String> list(MovementQuery query) {
        return service.list(query, Movement::getNumber);
    }

    private static RegisterMovementCommand manual(MovementType type, String category, String concept, String amount,
            String date, UUID key) {
        boolean transfer = type == MovementType.INTERNAL_TRANSFER;
        return new RegisterMovementCommand(10, type, LocalDate.parse(date), category, concept,
            transfer ? null : PaymentMethod.CASH, MovementAccount.GENERAL_CASH,
            transfer ? MovementAccount.PETTY_CASH : null, null, null, new BigDecimal(amount), null, key);
    }

    private Movement register(MovementType type, String category, String concept, String amount, String date) {
        return service.register(manual(type, category, concept, amount, date, UUID.randomUUID()), ACTOR, "Carla", TODAY);
    }

    private Invoice collect(String amount, String date, String reference) {
        var invoice = invoices.create(new CreateInvoiceCommand(invoice(10, InvoiceStatus.ISSUED,
            InvoiceReceiptType.CREDITO_FISCAL, PaymentCondition.CREDIT), UUID.randomUUID()), WITH_TAX_ID, ITEMS, ACTOR);
        receivables.register(new RegisterPaymentCommand(10, invoice.getId(), new BigDecimal(amount),
            LocalDate.parse(date), PaymentMethod.TRANSFER, reference, null, invoice.getVersion(), UUID.randomUUID()),
            ACTOR, "Ana", TODAY);
        return invoice;
    }

    private static SupplierPaymentRegisteredEvent paid(UUID paymentId, String number, String amount, String date,
            PurchaseRecordedEvent.Type type, String expenseCategory) {
        return SupplierPaymentRegisteredEvent.of(CREATED_AT, new SupplierPaymentRegisteredEvent.Data(paymentId, 10,
            number, UUID.randomUUID(), "COM-000001", type, "Alquiler del local", expenseCategory, null, "Inmobiliaria Sur",
            date, SupplierPaymentRegisteredEvent.Method.CARD, amount, null, null, "Carla Contable",
            CREATED_AT));
    }

    private void receive(String payload, String eventId, long offset) {
        consumer.onRecord(new IncomingRecord(SupplierPaymentRegisteredEvent.DEFAULT_TOPIC, 0, offset, "10", payload,
            CREATED_AT, eventId == null ? Map.of() : Map.of(MessagingService.EVENT_ID_HEADER, eventId)));
    }

    private void receive(SupplierPaymentRegisteredEvent event, long offset) {
        receive(JSON.writeValueAsString(event), event.id(), offset);
    }

    @Test
    void joinsCollectionsSupplierPaymentsAndManualMovements() {
        var invoice = collect("300.00", "2027-01-20", "TRX-77");
        receive(paid(UUID.randomUUID(), "PAG-000001", "120.00", "2027-01-21", PurchaseRecordedEvent.Type.EXPENSE,
            "RENT"), 1);
        register(MovementType.EXPENSE, "Otros egresos", "Multa", "30.00", "2027-01-21");
        register(MovementType.INTERNAL_TRANSFER, null, "Reposición de caja", "5000.00", "2027-01-22");

        var result = list(all());
        assertEquals(List.of("MOV-000002", "MOV-000001", "PAG-000001", "REC-000001"), result.page().items());
        var summary = result.summary();
        assertEquals(new BigDecimal("300.00"), summary.income());
        assertEquals(new BigDecimal("150.00"), summary.expense());
        assertEquals(new BigDecimal("150.00"), summary.net());
        assertEquals(List.of(
            new DayFlow(LocalDate.parse("2027-01-20"), new BigDecimal("300.00"), new BigDecimal("0.00")),
            new DayFlow(LocalDate.parse("2027-01-21"), new BigDecimal("0.00"), new BigDecimal("150.00"))),
            summary.byDay());
        assertEquals(List.of(new CategoryTotal("Alquiler", new BigDecimal("120.00")),
            new CategoryTotal("Otros egresos", new BigDecimal("30.00"))), summary.expensesByCategory());
        assertEquals(List.of("Alquiler", "Cobros de clientes", "Otros egresos"), summary.categories());

        var collection = service.list(query("", null, null, MovementOrigin.COLLECTION, null), m -> m).page().items()
            .getFirst();
        assertEquals(invoice.getId(), collection.getSourceId());
        assertEquals("Cobro de " + invoice.getNumber(), collection.getConcept());
        assertNull(collection.getAccount());
        assertEquals("Ana", collection.getCreatedByName());
        assertEquals(collection.getId(), service.get(10, collection.getId()).getId());
    }

    @Test
    void filtersAndSearches() {
        collect("300.00", "2027-01-20", "TRX-77");
        register(MovementType.INCOME, "Préstamo recibido", "Préstamo 100% aprobado", "900.00", "2027-01-23");

        assertEquals(List.of("REC-000001"), list(query("trx-77", null, null, null, null)).page().items());
        assertEquals(List.of("MOV-000001"), list(query("prestamo", null, null, null, null)).page().items());
        assertEquals(List.of("MOV-000001"), list(query("100%", null, null, null, null)).page().items());
        assertEquals(List.of("MOV-000001"),
            list(query("", LocalDate.parse("2027-01-21"), null, null, null)).page().items());
        assertTrue(list(query("", null, MovementType.EXPENSE, null, null)).page().items().isEmpty());

        // Al elegir una categoría, las demás siguen disponibles en el filtro.
        var byCategory = list(query("", null, null, null, "Préstamo recibido"));
        assertEquals(List.of("MOV-000001"), byCategory.page().items());
        assertEquals(new BigDecimal("900.00"), byCategory.summary().income());
        assertEquals(List.of("Cobros de clientes", "Préstamo recibido"), byCategory.summary().categories());
    }

    @Test
    void otherCompaniesSeeNothing() {
        var movement = register(MovementType.INCOME, "Otros ingresos", "Venta de equipo", "10.00", "2027-01-20");
        assertEquals(0, service.list(new MovementQuery(11, 0, 20, "", null, null, null, null, null, null), m -> m)
            .page().totalElements());
        var foreign = assertThrows(ServiceException.class, () -> service.get(11, movement.getId()));
        assertEquals(ErrorCode.NOT_FOUND, foreign.getCode());
    }

    @Test
    void registersOncePerKeyAndNeverInTheFuture() {
        var key = UUID.randomUUID();
        var command = manual(MovementType.INCOME, "Otros ingresos", "Reembolso", "10.00", "2027-01-25", key);
        var first = service.register(command, ACTOR, "Carla", TODAY);
        assertEquals(first.getId(), service.register(command, ACTOR, "Carla", TODAY).getId());
        assertEquals(MovementAccount.GENERAL_CASH, first.getAccount());
        assertEquals("Carla", first.getCreatedByName());
        assertNotNull(first.getCreatedAt());

        var future = assertThrows(ServiceException.class,
            () -> register(MovementType.INCOME, "Otros ingresos", "Mañana", "10.00", "2027-01-26"));
        assertEquals(ErrorCode.INVALID_ARGUMENT, future.getCode());
        assertEquals(1, list(all()).page().totalElements());
    }

    @Test
    void supplierPaymentsAreDeduplicatedAndInvalidMessagesQuarantined() {
        var event = paid(UUID.randomUUID(), "PAG-000001", "120.00", "2027-01-21", PurchaseRecordedEvent.Type.PURCHASE,
            null);
        receive(event, 1);
        receive(event, 2);
        assertEquals(1, list(all()).page().totalElements());
        assertEquals(List.of("Compras de mercancía"), list(all()).summary().categories());

        receive("{", null, 3);
        receive(JSON.writeValueAsString(event), UUID.randomUUID().toString(), 4);
        receive("{", null, 3);
        assertEquals(List.of("INVALID_PAYLOAD", "EVENT_ID_MISMATCH"), jdbc.queryForList(
            "SELECT reason FROM rejected_movement_messages ORDER BY kafka_offset", String.class));
    }
}
