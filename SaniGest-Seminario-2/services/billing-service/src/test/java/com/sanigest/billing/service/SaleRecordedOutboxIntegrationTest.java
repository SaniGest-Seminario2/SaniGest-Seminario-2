package com.sanigest.billing.service;

import static com.sanigest.billing.support.Invoices.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.billing.config.PostgreSqlTestConfig;
import com.sanigest.billing.dtos.command.CreateInvoiceCommand;
import com.sanigest.billing.dtos.command.InvoiceCommand;
import com.sanigest.billing.dtos.command.InvoiceLineCommand;
import com.sanigest.billing.dtos.command.UpdateInvoiceCommand;
import com.sanigest.billing.dtos.integration.CatalogItem;
import com.sanigest.billing.enums.status.InvoiceStatus;
import com.sanigest.billing.enums.type.InvoiceReceiptType;
import com.sanigest.billing.enums.type.PaymentCondition;
import com.sanigest.billing.enums.type.ProductType;
import com.sanigest.billing.repository.InvoiceRepository;
import com.sanigest.billing.support.Invoices;
import com.sanigest.contract.billing.event.SaleRecordedEvent;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import tools.jackson.databind.json.JsonMapper;

/** Issuing an invoice records in the outbox, in the same transaction, the sale for analytics. */
@SpringBootTest(properties = {
    "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1/realms/sanigest",
    "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://127.0.0.1:1/realms/sanigest/protocol/openid-connect/certs"
})
@Import(PostgreSqlTestConfig.class)
class SaleRecordedOutboxIntegrationTest {

    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired private InvoiceService service;
    @Autowired private InvoiceRepository repository;
    @Autowired private JdbcTemplate jdbc;

    @BeforeEach
    void clean() {
        Invoices.insertAccounts(jdbc);
        jdbc.update("DELETE FROM invoice_payments");
        jdbc.update("DELETE FROM payment_sequences");
        repository.deleteAll();
        jdbc.update("DELETE FROM invoice_sequences");
        jdbc.update("DELETE FROM ncf_sequences");
        NcfRanges.load(jdbc);
        jdbc.update("TRUNCATE outbox_events");
    }

    @Test
    void issuingRegistersOneSaleWithAllLinesAndNoPersonalData() {
        var key = UUID.randomUUID();
        var invoice = service.create(new CreateInvoiceCommand(cash(10, InvoiceStatus.ISSUED), key), WITH_TAX_ID, ITEMS,
            ACTOR);
        service.create(new CreateInvoiceCommand(cash(10, InvoiceStatus.ISSUED), key), WITH_TAX_ID, ITEMS, ACTOR);

        var rows = sales();
        assertEquals(1, rows.size());
        var row = rows.getFirst();
        assertEquals("10", row.get("partition_key"));
        assertEquals(invoice.getId().toString(), row.get("aggregate_id"));
        String payload = (String) row.get("payload");
        assertFalse(payload.contains(WITH_TAX_ID.name()));
        assertFalse(payload.contains("131000001"));

        var event = JSON.readValue(payload, SaleRecordedEvent.class);
        assertEquals(row.get("id").toString(), event.id());
        var data = event.data();
        assertEquals(invoice.getId(), data.saleId());
        assertEquals(10, data.companyId());
        assertEquals(CUSTOMER, data.customerId());
        assertEquals(ACTOR, data.createdBy());
        assertEquals("2026-12-20", data.issueDate());
        assertEquals(SaleRecordedEvent.PaymentCondition.CASH, data.paymentCondition());
        assertEquals(invoice.getTotal().setScale(2).toPlainString(), data.total());
        // Products and services: the sale includes both lines.
        assertEquals(2, data.lines().size());
        var product = data.lines().stream().filter(line -> line.productId().equals(PRODUCT)).findFirst().orElseThrow();
        assertEquals(SaleRecordedEvent.ItemType.PRODUCT, product.itemType());
        assertEquals("2", product.quantity());
        assertEquals("Resma papel carta", product.productName());
        assertEquals(Invoices.CATEGORY, product.categoryId());
        // What accounting needs: where the money came in and the rate of each line.
        assertEquals(SaleRecordedEvent.PaymentMethod.CASH, data.paymentMethod());
        assertEquals(Invoices.account(10), data.accountId());
        assertEquals(List.of("0.00", "0.00", "0.00"), List.of(data.legalTip(), data.selectiveTax(), data.otherTaxes()));
        assertEquals("18.00", product.itbisRate());
        assertFalse(product.itbisExempt());
        var service = data.lines().stream().filter(line -> line.productId().equals(SERVICE)).findFirst().orElseThrow();
        assertNull(service.categoryId());
        assertEquals("0.00", service.itbisRate());
        assertTrue(service.itbisExempt());
    }

    @Test
    void aCreditSaleHasNoAccountAndItsTaxesCompleteTheTotal() {
        var base = invoice(10, InvoiceStatus.ISSUED, InvoiceReceiptType.CREDITO_FISCAL, PaymentCondition.CREDIT);
        service.create(new CreateInvoiceCommand(taxed(base, null, taxes("10.00", "20.00", "230.00")), UUID.randomUUID()),
            WITH_TAX_ID, ITEMS, ACTOR);

        var data = JSON.readValue((String) sales().getFirst().get("payload"), SaleRecordedEvent.class).data();
        assertNull(data.paymentMethod());
        assertNull(data.accountId());
        assertEquals(List.of("230.00", "10.00", "20.00"), List.of(data.legalTip(), data.selectiveTax(), data.otherTaxes()));
        var parts = Stream.of(data.subtotal(), data.itbis(), data.legalTip(), data.selectiveTax(), data.otherTaxes())
            .map(BigDecimal::new).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertEquals(data.total(), parts.subtract(new BigDecimal(data.discount())).toPlainString());
    }

    /** At 0 % and exempt the ITBIS is the same, zero, but they are not the same sale for the tax authority. */
    @Test
    void eachLineSaysWhetherItIsTaxedAtZeroOrExempt() {
        var lines = sold(line(PRODUCT, "18", false), line(PRODUCT, "0", false), line(SERVICE, "0", true)).lines();

        assertEquals(List.of("18.00 false 90.00", "0.00 false 0.00", "0.00 true 0.00"), lines.stream()
            .map(line -> line.itbisRate() + " " + line.itbisExempt() + " " + line.itbis()).toList());
    }

    @Test
    void anInvoiceWithOnlyServicesIsAlsoASale() {
        var data = sold(line(SERVICE, "18", false));

        assertEquals(List.of(SaleRecordedEvent.ItemType.SERVICE), data.lines().stream()
            .map(SaleRecordedEvent.Line::itemType).toList());
        assertEquals("590.00", data.total());
    }

    /** The reports add up the variants by it, even if the catalog renames it later. */
    @Test
    void aVariantCarriesItsParent() {
        var parentId = UUID.randomUUID();
        var variant = new CatalogItem("Camiseta - M / Rojo", ProductType.PRODUCT, true, null, new BigDecimal("500.00"), "UNIT", false,
            false, null, parentId, "Camiseta", false);
        service.create(new CreateInvoiceCommand(cash(10, InvoiceStatus.ISSUED), UUID.randomUUID()), WITH_TAX_ID,
            Map.of(PRODUCT, variant, SERVICE, ITEMS.get(SERVICE)), ACTOR);

        var lines = JSON.readValue((String) sales().getFirst().get("payload"), SaleRecordedEvent.class).data().lines();
        assertEquals(List.of(parentId + " Camiseta", "null null"), lines.stream()
            .map(line -> line.parentId() + " " + line.parentName()).toList());
    }

    /** The units sold of an item only add up if they are all in its own. */
    @Test
    void aBoxCountsAsTheUnitsItHolds() {
        var line = sold(line(PRODUCT, "18", false).withUnit("BOX", new BigDecimal("12"))).lines().getFirst();
        assertEquals(List.of("12", "41.6667", "500.00"), List.of(line.quantity(), line.unitPrice(), line.subtotal()));
    }

    private SaleRecordedEvent.Data sold(InvoiceLineCommand... lines) {
        var base = cash(10, InvoiceStatus.ISSUED);
        service.create(new CreateInvoiceCommand(new InvoiceCommand(base.companyId(), base.customerId(), base.receiptType(),
            base.paymentCondition(), base.issueDate(), base.dueDate(), base.notes(), base.status(), List.of(lines),
            base.cashPayment(), null, null, null), UUID.randomUUID()), WITH_TAX_ID, ITEMS, ACTOR);
        return JSON.readValue((String) sales().getFirst().get("payload"), SaleRecordedEvent.class).data();
    }

    private static InvoiceLineCommand line(UUID item, String itbisRate, boolean exempt) {
        return new InvoiceLineCommand(item, BigDecimal.ONE, new BigDecimal("500.00"), BigDecimal.ZERO,
            new BigDecimal(itbisRate), exempt);
    }

    @Test
    void draftRegistersNothingUntilItIsIssued() {
        var draft = service.create(new CreateInvoiceCommand(cash(10, InvoiceStatus.DRAFT), UUID.randomUUID()),
            WITH_TAX_ID, ITEMS, ACTOR);
        assertTrue(sales().isEmpty());

        service.update(new UpdateInvoiceCommand(draft.getId(), draft.getVersion(), cash(10, InvoiceStatus.ISSUED)),
            WITH_TAX_ID, ITEMS, ACTOR);

        assertEquals(1, sales().size());
    }

    private List<Map<String, Object>> sales() {
        return jdbc.queryForList("SELECT id, partition_key, aggregate_id, payload::text AS payload FROM outbox_events "
            + "WHERE topic = ?", SaleRecordedEvent.DEFAULT_TOPIC);
    }
}
