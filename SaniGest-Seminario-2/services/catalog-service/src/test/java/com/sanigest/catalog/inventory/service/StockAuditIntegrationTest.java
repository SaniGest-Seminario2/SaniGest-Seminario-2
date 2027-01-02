package com.sanigest.catalog.inventory.service;

import static com.sanigest.catalog.support.ProductCommands.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.catalog.config.PostgreSqlTestConfig;
import com.sanigest.catalog.inventory.StockSettings;
import com.sanigest.catalog.inventory.dtos.command.AdjustStockCommand;
import com.sanigest.catalog.inventory.dtos.command.RevalueStockCommand;
import com.sanigest.catalog.inventory.dtos.command.SaveStockTransferCommand;
import com.sanigest.catalog.inventory.dtos.command.SaveWarehouseCommand;
import com.sanigest.catalog.inventory.dtos.view.StockTransfer;
import com.sanigest.catalog.inventory.dtos.view.StockTransferAction;
import com.sanigest.catalog.inventory.enums.category.StockAdjustmentReason;
import com.sanigest.catalog.service.ProductService;
import com.sanigest.contract.audit.event.DocumentAuditedEvent;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import tools.jackson.databind.json.JsonMapper;

/** What each operation of the inventory leaves in the outbox for the company's audit log. */
@SpringBootTest(properties = {
    "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1/realms/sanigest",
    "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://127.0.0.1:1/realms/sanigest/protocol/openid-connect/certs"
})
@Import(PostgreSqlTestConfig.class)
class StockAuditIntegrationTest {

    private static final UUID CREATOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");
    private static final UUID EDITOR = UUID.fromString("5a0d3c1e-7b42-4f6a-9e18-2c4d6e8f0a1b");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired private ProductService products;
    @Autowired private StockAdjustmentService adjustments;
    @Autowired private StockRevaluationService revaluations;
    @Autowired private StockTransferService transfers;
    @Autowired private WarehouseService warehouses;
    @Autowired private StockLevelService levels;
    @Autowired private JdbcTemplate jdbc;

    private UUID laptop;
    private UUID mouse;
    private UUID mainWarehouse;

    @BeforeEach
    void createProducts() {
        clean();
        laptop = products.create(tracked(10, "Laptop", "LAP-1", "30", "1"), CREATOR).getId();
        mouse = products.create(tracked(10, "Mouse", "MOU-1", "8", "1"), CREATOR).getId();
        mainWarehouse = jdbc.queryForObject("SELECT id FROM warehouses WHERE company_id = 10", UUID.class);
        jdbc.update("DELETE FROM outbox_events");
    }

    @AfterEach
    void clean() {
        jdbc.update("""
            TRUNCATE warehouses, stock_levels, products, product_sku_counters, stock_movements, stock_adjustments,
                stock_adjustment_sequences, stock_revaluations, stock_revaluation_sequences, stock_transfers,
                stock_transfer_sequences, outbox_events CASCADE""");
    }

    private List<DocumentAuditedEvent.Data> recorded() {
        return jdbc.queryForList("SELECT payload::text FROM outbox_events WHERE topic = ? ORDER BY created_at", String.class,
            DocumentAuditedEvent.DEFAULT_TOPIC).stream().map(json -> JSON.readValue(json, DocumentAuditedEvent.class).data())
            .toList();
    }

    private List<String> recordedActions() {
        return recorded().stream().map(data -> data.action() + " " + data.documentType() + " " + data.documentNumber()).toList();
    }

    private DocumentAuditedEvent.Data last() {
        return recorded().getLast();
    }

    /** {@code before -> after} of each field. */
    private static Map<String, String> changesOf(DocumentAuditedEvent.Data data) {
        return data.changes().stream().collect(Collectors.toMap(DocumentAuditedEvent.Change::field,
            change -> change.before() + " -> " + change.after()));
    }

    private static SaveWarehouseCommand warehouse(String name, boolean isDefault) {
        return new SaveWarehouseCommand(10, "ALM-02", name, null, true, isDefault);
    }

    private static StockTransferAction action(StockTransfer transfer) {
        return new StockTransferAction(10, transfer.id(), UUID.randomUUID(), transfer.version());
    }

    private static List<SaveStockTransferCommand.Line> laptops(UUID laptop, String quantity) {
        return List.of(new SaveStockTransferCommand.Line(laptop, dec(quantity)));
    }

    @Test
    void anAdjustmentTellsWhatThereWasAndWhatWasCounted() {
        var command = new AdjustStockCommand(10, mainWarehouse, UUID.randomUUID(), StockAdjustmentReason.DAMAGE, "Se mojaron",
            List.of(new AdjustStockCommand.Line(laptop, dec("30"), dec("28")), new AdjustStockCommand.Line(mouse, dec("8"), dec("8"))));
        adjustments.adjust(command, EDITOR);
        adjustments.adjust(command, EDITOR);

        assertEquals(List.of("CREATED STOCK_ADJUSTMENT AJU-000001"), recordedActions(), "repeating it is not another one");
        assertEquals(EDITOR, last().actorUserId());
        assertEquals("Se mojaron", last().reason());
        assertEquals(Map.of("adjustmentReason", "null -> DAMAGE", "warehouseId", "null -> " + mainWarehouse,
            "lines." + laptop, "Laptop | 30 -> Laptop | 28"), changesOf(last()), "the mouse has no difference");
    }

    @Test
    void aRevaluationIsAChangeOfTheProduct() {
        var revaluation = revaluations.revalue(new RevalueStockCommand(10, UUID.randomUUID(), laptop, dec("800.00"),
            "Bajó de precio"), EDITOR);

        assertEquals(List.of("UPDATED PRODUCT LAP-1"), recordedActions());
        assertEquals("Bajó de precio", last().reason());
        var changes = changesOf(last());
        assertEquals("25500.00 -> 24000.00", changes.get("inventoryValue"));
        assertEquals("null -> " + revaluation.number(), changes.get("revaluationNumber"));
        assertTrue(changes.containsKey("averageCost"));
    }

    @Test
    void eachStepOfATransferIsRecorded() {
        UUID branch = warehouses.create(warehouse("Sucursal", false), CREATOR).id();
        jdbc.update("DELETE FROM outbox_events");
        var draft = transfers.create(new SaveStockTransferCommand(10, mainWarehouse, branch, null, laptops(laptop, "5")),
            UUID.randomUUID(), CREATOR);
        var edited = transfers.update(draft.id(), new SaveStockTransferCommand(10, mainWarehouse, branch, null,
            laptops(laptop, "10")), draft.version(), EDITOR);
        assertEquals(EDITOR, last().actorUserId());
        assertEquals(Map.of("lines." + laptop, "Laptop | 5 -> Laptop | 10"), changesOf(last()));

        var sent = transfers.send(action(edited), EDITOR);
        assertEquals(Map.of("status", "DRAFT -> IN_TRANSIT"), changesOf(last()));
        var partly = transfers.receive(action(sent), laptops(laptop, "8"), EDITOR);
        assertEquals(Map.of("received." + laptop, "null -> Laptop | 8"), changesOf(last()));

        transfers.close(action(partly), "Se perdió una caja", EDITOR);
        assertEquals("Se perdió una caja", last().reason());
        assertEquals(Map.of("status", "IN_TRANSIT -> RECEIVED", "adjustmentNumber", "null -> AJU-000001"), changesOf(last()));
        String transfer = " STOCK_TRANSFER " + draft.number();
        assertEquals(List.of("CREATED" + transfer, "UPDATED" + transfer, "UPDATED" + transfer, "UPDATED" + transfer,
            "CREATED STOCK_ADJUSTMENT AJU-000001", "UPDATED" + transfer), recordedActions());

        var other = transfers.create(new SaveStockTransferCommand(10, mainWarehouse, branch, null, laptops(laptop, "1")),
            UUID.randomUUID(), CREATOR);
        transfers.cancel(action(other), EDITOR);
        assertEquals("VOIDED STOCK_TRANSFER " + other.number(), recordedActions().getLast());
    }

    @Test
    void makingAWarehouseTheDefaultIsRecordedInBoth() {
        var branch = warehouses.create(warehouse("Sucursal", false), CREATOR);
        assertEquals(List.of("CREATED WAREHOUSE ALM-02"), recordedActions());
        var updated = warehouses.update(branch.id(), warehouse("Sucursal", false), branch.version(), EDITOR);
        assertEquals(1, recorded().size(), "saving without changes");

        warehouses.update(branch.id(), warehouse("Sucursal", true), updated.version(), EDITOR);
        var changes = recorded().subList(1, 3).stream()
            .collect(Collectors.toMap(data -> UUID.fromString(data.documentId()), data -> changesOf(data)));
        assertEquals(Map.of(branch.id(), Map.of("isDefault", "false -> true"),
            mainWarehouse, Map.of("isDefault", "true -> false")), changes);
        assertEquals(EDITOR, last().actorUserId());
    }

    @Test
    void theLimitsOfAWarehouseAreAChangeOfTheProduct() {
        var settings = new StockSettings(10, laptop, dec("4"), null, "Pasillo 1");
        var level = levels.update(settings, mainWarehouse,
            jdbc.queryForObject("SELECT version FROM stock_levels WHERE product_id = ?", Long.class, laptop), EDITOR);
        levels.update(settings, mainWarehouse, level.version(), EDITOR);

        assertEquals(List.of("UPDATED PRODUCT LAP-1"), recordedActions(), "the second one changed nothing");
        assertEquals(EDITOR, last().actorUserId());
        assertEquals(Set.of("minStock", "warehouseId"), changesOf(last()).keySet());
    }
}
