package com.sanigest.purchasing.service;

import static com.sanigest.purchasing.support.PurchaseCommands.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.contract.purchasing.event.PurchaseRecordedEvent;
import com.sanigest.contract.purchasing.event.SupplierPaymentRegisteredEvent;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.purchasing.config.PostgreSqlTestConfig;
import com.sanigest.purchasing.dtos.command.CreatePurchaseCommand;
import com.sanigest.purchasing.dtos.command.RegisterSupplierPaymentCommand;
import com.sanigest.purchasing.dtos.integration.CatalogProduct;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.entity.Supplier;
import com.sanigest.purchasing.enums.status.PurchaseStatus;
import com.sanigest.purchasing.enums.type.PaymentCondition;
import com.sanigest.purchasing.enums.type.PurchaseType;
import com.sanigest.purchasing.enums.type.SupplierPaymentMethod;
import com.sanigest.purchasing.repository.PurchaseRepository;
import com.sanigest.purchasing.repository.SupplierPaymentRepository;
import com.sanigest.purchasing.repository.SupplierRepository;
import com.sanigest.purchasing.support.SupplierCommands;
import com.sanigest.purchasing.worker.SupplierPaymentBackfill;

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

import tools.jackson.databind.json.JsonMapper;

/** A payment records in the outbox, in the same transaction, the money out for "Ingresos y egresos". */
@SpringBootTest(properties = {
    "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1/realms/sanigest",
    "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://127.0.0.1:1/realms/sanigest/protocol/openid-connect/certs"
})
@Import(PostgreSqlTestConfig.class)
class SupplierPaymentOutboxIntegrationTest {

    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");
    private static final LocalDate TODAY = LocalDate.parse("2026-04-15");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired private PurchaseService purchases;
    @Autowired private PayableService service;
    @Autowired private SupplierPaymentBackfill backfill;
    @Autowired private PurchaseRepository purchaseRepository;
    @Autowired private SupplierPaymentRepository paymentRepository;
    @Autowired private SupplierRepository suppliers;
    @Autowired private JdbcTemplate jdbc;

    private Purchase purchase;

    @BeforeEach
    void setUp() {
        reset();
        UUID supplier = suppliers.save(Supplier.create(SupplierCommands.cash(10, null), ACTOR)).getId();
        purchase = purchases.create(new CreatePurchaseCommand(purchase(10, supplier, PurchaseStatus.REGISTERED,
            PaymentCondition.CREDIT), UUID.randomUUID()), Map.of(PRODUCT, new CatalogProduct("Papel bond carta", true, true)), ACTOR);
    }

    @AfterEach
    void reset() {
        paymentRepository.deleteAll();
        purchaseRepository.deleteAll();
        suppliers.deleteAll();
        jdbc.update("DELETE FROM purchase_sequences");
        jdbc.update("DELETE FROM supplier_payment_sequences");
        jdbc.update("TRUNCATE outbox_events");
    }

    private RegisterSupplierPaymentCommand pay(String amount, UUID key) {
        return new RegisterSupplierPaymentCommand(10, purchase.getId(), new BigDecimal(amount),
            LocalDate.parse("2026-03-20"), SupplierPaymentMethod.TRANSFER, ACCOUNT, "TRX-1", null,
            purchase.getVersion(), key);
    }

    private void register(RegisterSupplierPaymentCommand command) {
        service.register(command, EnumSet.allOf(PurchaseType.class), ACTOR, "Carla Contable", TODAY);
    }

    private List<SupplierPaymentRegisteredEvent> events() {
        return jdbc.queryForList("SELECT payload::text FROM outbox_events WHERE topic = ? ORDER BY created_at",
                String.class, SupplierPaymentRegisteredEvent.DEFAULT_TOPIC).stream()
            .map(json -> JSON.readValue(json, SupplierPaymentRegisteredEvent.class)).toList();
    }

    @Test
    void aPaymentIsPublishedOnceEvenWhenItsKeyIsRepeated() {
        var command = pay("100.00", UUID.randomUUID());
        register(command);
        register(command);

        var data = events().getFirst().data();
        assertEquals(1, events().size());
        assertEquals("PAG-000001", data.number());
        assertEquals(purchase.getId(), data.purchaseId());
        assertEquals(PurchaseRecordedEvent.Type.PURCHASE, data.purchaseType());
        assertEquals("Papel bond carta", data.concept());
        assertEquals("100.00", data.amount());
        assertEquals(List.of("0.00", "0.00", "100.00"), List.of(data.isrWithheld(), data.itbisWithheld(), data.gross()));
        assertEquals("2026-03-20", data.paymentDate());
        assertEquals("Carla Contable", data.createdByName());
        assertEquals(ACCOUNT, data.accountId());
        assertEquals(paymentRepository.findAll().getFirst().getCreatedAt(), data.createdAt());
    }

    @Test
    void aRejectedPaymentIsNotPublished() {
        assertThrows(ServiceException.class, () -> register(pay("9999.00", UUID.randomUUID())));
        assertTrue(events().isEmpty());
    }

    @Test
    void theBackfillPublishesOnlyPaymentsWithoutEvent() {
        register(pay("100.00", UUID.randomUUID()));
        var original = events().getFirst();
        assertEquals(0, backfill.run());

        jdbc.update("TRUNCATE outbox_events");
        assertEquals(1, backfill.run());
        assertEquals(0, backfill.run());
        assertEquals(original.eventId(), events().getFirst().eventId());
        assertEquals(original.data(), events().getFirst().data());
    }

    private Purchase cash(PurchaseStatus status) {
        return purchases.create(new CreatePurchaseCommand(purchase(10, purchase.getSupplierId(), status,
            PaymentCondition.CASH), UUID.randomUUID()), Map.of(PRODUCT, new CatalogProduct("Papel bond carta", true, true)), ACTOR);
    }

    @Test
    void aCashPurchaseIsPublishedWhenRegisteredNotAsADraft() {
        var draft = cash(PurchaseStatus.DRAFT);
        assertTrue(events().isEmpty());
        purchases.update(new com.sanigest.purchasing.dtos.command.UpdatePurchaseCommand(draft.getId(), draft.getVersion(),
            purchase(10, purchase.getSupplierId(), PurchaseStatus.REGISTERED, PaymentCondition.CASH)),
            Map.of(PRODUCT, new CatalogProduct("Papel bond carta", true, true)), ACTOR);

        assertEquals(1, events().size());
        var data = events().getFirst().data();
        assertTrue(data.ofCashPurchase());
        assertEquals(draft.getNumber(), data.number());
        assertEquals("212.40", data.amount());
        assertEquals("2026-03-10", data.paymentDate());
        assertEquals(SupplierPaymentRegisteredEvent.Method.CASH, data.method());
        assertEquals(ACCOUNT, data.accountId());
        assertEquals(0, backfill.run());
    }

    @Test
    void theBackfillPublishesOldCashPurchasesWithoutMethodNorAccount() {
        var old = cash(PurchaseStatus.REGISTERED);
        cash(PurchaseStatus.DRAFT);
        jdbc.update("UPDATE purchases SET payment_method = NULL, payment_account_id = NULL WHERE id = ?", old.getId());
        jdbc.update("TRUNCATE outbox_events");

        assertEquals(1, backfill.run());
        assertEquals(0, backfill.run());
        var data = events().getFirst().data();
        assertEquals(old.getId(), data.paymentId());
        assertEquals(null, data.method());
        assertEquals(null, data.accountId());
    }
}
