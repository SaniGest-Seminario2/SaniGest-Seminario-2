package com.sanigest.billing.messaging;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.contract.billing.event.CustomerPaymentRegisteredEvent;
import com.sanigest.contract.billing.event.MoneyMovementEvent;
import com.sanigest.contract.billing.event.SaleCreditedEvent;
import com.sanigest.contract.billing.event.SaleRecordedEvent;
import com.sanigest.contract.billing.event.SaleRecordedEvent.ItemType;
import com.sanigest.contract.billing.event.SaleRecordedEvent.PaymentMethod;
import com.sanigest.contract.inventory.event.StockValuedEvent;
import com.sanigest.contract.purchasing.event.PurchaseRecordedEvent;
import com.sanigest.contract.purchasing.event.SupplierNoteRecordedEvent;
import com.sanigest.contract.purchasing.event.SupplierPaymentRegisteredEvent;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.json.JsonMapper;

/**
 * Every default posting rule can be built from one event, as it travels through Kafka, without asking any service: this is what
 * the contracts promise to accounting. The rules here only prove it; accounting-service will have its own.
 *
 * <p>In each entry a debit is positive and a credit negative, and the accounts are the codes of the default chart. {@code MONEY} is
 * the child of the money account the event names.
 */
class PostingTableContractTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Instant NOW = Instant.parse("2026-12-23T10:00:00Z");
    private static final UUID ID = UUID.fromString("7c9e6679-7425-40de-944b-e07fc1f90ae7");
    private static final UUID ACCOUNT = UUID.fromString("5f0c1f5e-3a52-4c1b-8a55-0d6c1e2f3a4b");
    private static final String MONEY = "MONEY " + ACCOUNT;
    private static final String DATE = "2026-12-23";

    // === Sales ===

    private static SaleRecordedEvent sale(PaymentMethod method) {
        var goods = new SaleRecordedEvent.Line(ID, "Papel", ItemType.PRODUCT, "1", "1100", "1100.00", "100.00", "180.00", "1180.00",
            "18.00", false, null, null, null);
        var service = new SaleRecordedEvent.Line(ID, "Instalación", ItemType.SERVICE, "1", "500", "500.00", "0.00", "0.00",
            "500.00", "0.00", true, null, null, null);
        return SaleRecordedEvent.of(NOW, new SaleRecordedEvent.Data(ID, 7, "FAC-000001", DATE, method == null ? DATE : null,
            method == null ? SaleRecordedEvent.PaymentCondition.CREDIT : SaleRecordedEvent.PaymentCondition.CASH,
            SaleRecordedEvent.ReceiptType.CONSUMIDOR_FINAL, ID, ID, "1600.00", "100.00", "180.00", "1860.00",
            List.of(goods, service), method, method == null ? null : ACCOUNT, "150.00", "10.00", "20.00"));
    }

    private static Entry post(SaleRecordedEvent event) {
        var data = read(event, SaleRecordedEvent.class).data();
        var entry = new Entry().add(data.paymentMethod() == null ? "1.1.03" : money(data.accountId()), data.total());
        data.lines().forEach(line -> entry.subtract(line.itemType() == ItemType.PRODUCT ? "4.1" : "4.2", line.subtotal())
            .add(line.itemType() == ItemType.PRODUCT ? "4.1" : "4.2", line.discount()));
        return entry.subtract("2.3.01", data.itbis()).subtract("2.1.02", data.legalTip())
            .subtract("2.3.06", data.selectiveTax()).subtract("2.3.06", data.otherTaxes());
    }

    @Test
    void aSaleInCashAndOnCredit() {
        assertEntry(post(sale(PaymentMethod.CARD)), MONEY, "1860.00", "4.1", "-1000.00", "4.2", "-500.00", "2.3.01", "-180.00",
            "2.1.02", "-150.00", "2.3.06", "-30.00");
        assertEntry(post(sale(null)), "1.1.03", "1860.00", "4.1", "-1000.00", "4.2", "-500.00", "2.3.01", "-180.00",
            "2.1.02", "-150.00", "2.3.06", "-30.00");
    }

    private static Entry post(SaleCreditedEvent event) {
        var data = read(event, SaleCreditedEvent.class).data();
        var entry = new Entry();
        data.lines().forEach(line -> entry.add("4.1 returns " + line.itemType(), line.subtotal())
            .subtract("4.1 returns " + line.itemType(), line.discount()));
        entry.add("2.3.01", data.itbis()).add("2.1.02", data.legalTip()).add("2.3.06", data.selectiveTax())
            .add("2.3.06", data.otherTaxes()).subtract("1.1.03", data.balanceReduced());
        return new BigDecimal(data.refunded()).signum() == 0 ? entry
            : entry.subtract(money(data.refundAccountId()), data.refunded());
    }

    private static SaleCreditedEvent credited(String itbis, String total, String balanceReduced, String refunded, boolean late) {
        return SaleCreditedEvent.of(NOW, new SaleCreditedEvent.Data(ID, ID, 7, "NC-000001", DATE, "10000.00", "0.00", itbis, total,
            List.of(new SaleCreditedEvent.Line(1, "1", "10000.00", "0.00", itbis, total, ItemType.PRODUCT)), balanceReduced,
            refunded, PaymentMethod.TRANSFER, ACCOUNT, true, late, "0.00", "0.00", "0.00"));
    }

    @Test
    void aCreditNoteWithPartBalanceAndPartRefundAndALateOne() {
        assertEntry(post(credited("1800.00", "11800.00", "5000.00", "6800.00", false)), "4.1 returns PRODUCT", "10000.00",
            "2.3.01", "1800.00", "1.1.03", "-5000.00", MONEY, "-6800.00");
        assertEntry(post(credited("0.00", "10000.00", "10000.00", "0.00", true)), "4.1 returns PRODUCT", "10000.00",
            "1.1.03", "-10000.00");
    }

    private static Entry collection(String received, PaymentMethod method, String isr, String itbis, String amount) {
        var data = read(CustomerPaymentRegisteredEvent.of(NOW, new CustomerPaymentRegisteredEvent.Data(ID, 7, "REC-000001", ID,
            "FAC-000001", ID, DATE, amount, isr, itbis, received, method, method == null ? null : ACCOUNT, ID)),
            CustomerPaymentRegisteredEvent.class).data();
        var entry = new Entry().add("1.1.08", data.isrWithheld()).add("1.1.09", data.itbisWithheld())
            .subtract("1.1.03", data.amount());
        return data.accountId() == null ? entry : entry.add(money(data.accountId()), data.received());
    }

    @Test
    void aCollectionWithWithholdingsAndOneFullyWithheld() {
        assertEntry(collection("10260.00", PaymentMethod.TRANSFER, "1000.00", "540.00", "11800.00"), MONEY, "10260.00",
            "1.1.08", "1000.00", "1.1.09", "540.00", "1.1.03", "-11800.00");
        assertEntry(collection("0.00", null, "1000.00", "0.00", "1000.00"), "1.1.08", "1000.00", "1.1.03", "-1000.00");
    }

    // === Purchases ===

    /** 1000.00 + 180.00 of ITBIS, 80.00 of them taken to cost, and 50.00 of other taxes. */
    private static Entry purchase(PurchaseRecordedEvent.Type type, String expenseCategory, String assetCategory) {
        var data = read(PurchaseRecordedEvent.of(NOW, new PurchaseRecordedEvent.Data(ID, 7, "CMP-000001", type, DATE, null,
            PurchaseRecordedEvent.PaymentCondition.CASH, null, ID, expenseCategory, assetCategory, ID, "1000.00", "0.00",
            "180.00", "1230.00", List.of(), "130.00", "100.00", "0.00", "80.00", "0.00", "50.00", "0.00")),
            PurchaseRecordedEvent.class).data();
        String destination = destination(data.type(), "1.1.06", data.expenseCategory(), data.assetCategory());
        return new Entry().add(destination, data.subtotal()).subtract(destination, data.discount())
            .add(destination, data.itbisToCost()).add(destination, data.selectiveTax()).add(destination, data.otherTaxes())
            .add(destination, data.legalTip()).add("1.1.05", data.itbisDeductible()).subtract("2.1.01", data.total());
    }

    private static String destination(PurchaseRecordedEvent.Type type, String goods, String expenseCategory,
            String assetCategory) {
        return switch (type) {
            case PURCHASE -> goods;
            case EXPENSE -> "6 " + expenseCategory;
            case ASSET -> "1.2 " + assetCategory;
        };
    }

    @Test
    void aPurchaseOfGoodsAnExpenseAndAnAsset() {
        assertEntry(purchase(PurchaseRecordedEvent.Type.PURCHASE, null, null), "1.1.06", "1130.00", "1.1.05", "100.00",
            "2.1.01", "-1230.00");
        assertEntry(purchase(PurchaseRecordedEvent.Type.EXPENSE, "RENT", null), "6 RENT", "1130.00", "1.1.05", "100.00",
            "2.1.01", "-1230.00");
        assertEntry(purchase(PurchaseRecordedEvent.Type.ASSET, null, "VEHICLES"), "1.2 VEHICLES", "1130.00", "1.1.05", "100.00",
            "2.1.01", "-1230.00");
    }

    private static Entry supplierPayment(UUID purchase, String amount, String isr, String itbis, String gross,
            SupplierPaymentRegisteredEvent.NoteKind noteKind) {
        var data = read(SupplierPaymentRegisteredEvent.of(NOW, new SupplierPaymentRegisteredEvent.Data(ID, 7, "PAG-000001", purchase,
            "CMP-000001", PurchaseRecordedEvent.Type.EXPENSE, "Asesoría", "PROFESSIONAL_SERVICES", null, "Ana", DATE,
            SupplierPaymentRegisteredEvent.Method.TRANSFER, amount, "TRX-1", null, "Carla", NOW, ACCOUNT, noteKind, isr, itbis,
            gross)), SupplierPaymentRegisteredEvent.class).data();
        if (data.noteKind() == SupplierPaymentRegisteredEvent.NoteKind.CREDIT) {
            return new Entry().add(money(data.accountId()), data.amount()).subtract("2.1.01", data.gross());
        }
        return new Entry().add("2.1.01", data.gross()).subtract(money(data.accountId()), data.amount())
            .subtract("2.3.02", data.isrWithheld()).subtract("2.3.03", data.itbisWithheld());
    }

    @Test
    void aSupplierPaymentACashPurchaseAndTheMoneyOfANote() {
        for (UUID purchase : List.of(ID, UUID.randomUUID())) {
            assertEntry(supplierPayment(purchase, "8500.00", "1500.00", "1800.00", "11800.00", null), "2.1.01", "11800.00",
                MONEY, "-8500.00", "2.3.02", "-1500.00", "2.3.03", "-1800.00");
        }
        assertEntry(supplierPayment(UUID.randomUUID(), "118.00", "0.00", "0.00", "118.00",
            SupplierPaymentRegisteredEvent.NoteKind.CREDIT), MONEY, "118.00", "2.1.01", "-118.00");
        assertEntry(supplierPayment(UUID.randomUUID(), "118.00", "0.00", "0.00", "118.00",
            SupplierPaymentRegisteredEvent.NoteKind.DEBIT), "2.1.01", "118.00", MONEY, "-118.00");
    }

    /** 100.00 + 18.00 of ITBIS, half of it taken to cost by the invoice. */
    private static Entry supplierNote(SupplierNoteRecordedEvent.Kind kind, PurchaseRecordedEvent.Type type, boolean goodsReturned) {
        var data = read(SupplierNoteRecordedEvent.of(NOW, new SupplierNoteRecordedEvent.Data(ID, ID, 7, "NPR-000001", kind, DATE,
            type, type == PurchaseRecordedEvent.Type.EXPENSE ? "RENT" : null, "100.00", "18.00", "118.00", "9.00", "9.00",
            goodsReturned, type == PurchaseRecordedEvent.Type.ASSET ? "VEHICLES" : null)), SupplierNoteRecordedEvent.class).data();
        String destination = destination(data.purchaseType(), "5.2", data.expenseCategory(), data.assetCategory());
        var entry = new Entry().add(destination, data.net()).add(destination, data.extraCost())
            .add("1.1.05", data.itbisDeductible()).subtract("2.1.01", data.total());
        return data.kind() == SupplierNoteRecordedEvent.Kind.DEBIT ? entry : entry.reversed();
    }

    @Test
    void theNotesOfASupplier() {
        assertEntry(supplierNote(SupplierNoteRecordedEvent.Kind.CREDIT, PurchaseRecordedEvent.Type.EXPENSE, false), "2.1.01",
            "118.00", "6 RENT", "-109.00", "1.1.05", "-9.00");
        assertEntry(supplierNote(SupplierNoteRecordedEvent.Kind.CREDIT, PurchaseRecordedEvent.Type.ASSET, false), "2.1.01",
            "118.00", "1.2 VEHICLES", "-109.00", "1.1.05", "-9.00");
        assertEntry(supplierNote(SupplierNoteRecordedEvent.Kind.DEBIT, PurchaseRecordedEvent.Type.PURCHASE, false), "5.2",
            "109.00", "1.1.05", "9.00", "2.1.01", "-118.00");

        // With goods returned, each event posts its part: between both, 5.2 keeps the difference with the moving average.
        var note = supplierNote(SupplierNoteRecordedEvent.Kind.CREDIT, PurchaseRecordedEvent.Type.PURCHASE, true);
        var stock = stock(StockValuedEvent.Kind.SUPPLIER_RETURN, "-95.00");
        assertEntry(note, "2.1.01", "118.00", "5.2", "-109.00", "1.1.05", "-9.00");
        assertEntry(note.plus(stock), "2.1.01", "118.00", "1.1.04", "-95.00", "1.1.05", "-9.00", "5.2", "-14.00");
    }

    // === Inventory ===

    private static Entry stock(StockValuedEvent.Kind kind, String value) {
        var line = new StockValuedEvent.Line(1, ID, ID, new BigDecimal(value).signum() < 0 ? BigDecimal.ONE.negate() : BigDecimal.ONE,
            new BigDecimal(value).abs(), new BigDecimal(value), BigDecimal.ZERO, null);
        var data = read(StockValuedEvent.of(NOW, new StockValuedEvent.Data(7, kind, ID, "CMP-000001", null, null,
            LocalDate.parse(DATE), List.of(line))), StockValuedEvent.class).data();
        String counterpart = switch (data.kind()) {
            case SALE, CUSTOMER_RETURN -> "5.1";
            case PURCHASE -> "1.1.06";
            case INITIAL, SUPPLIER_RETURN, ADJUSTMENT, REVALUATION -> "5.2";
        };
        var entry = new Entry();
        data.lines().forEach(moved -> entry.add("1.1.04", moved.value().toPlainString())
            .subtract(counterpart, moved.value().toPlainString()));
        return entry;
    }

    @Test
    void theStockThatComesInAndGoesOut() {
        assertEntry(stock(StockValuedEvent.Kind.SALE, "-700.00"), "5.1", "700.00", "1.1.04", "-700.00");
        assertEntry(stock(StockValuedEvent.Kind.CUSTOMER_RETURN, "700.00"), "1.1.04", "700.00", "5.1", "-700.00");
        assertEntry(stock(StockValuedEvent.Kind.PURCHASE, "1130.00"), "1.1.04", "1130.00", "1.1.06", "-1130.00");
        assertEntry(stock(StockValuedEvent.Kind.ADJUSTMENT, "-50.00"), "5.2", "50.00", "1.1.04", "-50.00");
        assertEntry(stock(StockValuedEvent.Kind.ADJUSTMENT, "50.00"), "1.1.04", "50.00", "5.2", "-50.00");
    }

    // === Manual movements ===

    private static final UUID OTHER_ACCOUNT = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");

    private static Entry movement(MoneyMovementEvent.Type type, String category, MoneyMovementEvent.TaxType taxType, boolean voided) {
        boolean transfer = type == MoneyMovementEvent.Type.INTERNAL_TRANSFER;
        var values = new MoneyMovementEvent.Data(ID, 7, "MOV-000001", type, category, DATE, "500.00", ACCOUNT,
            transfer ? OTHER_ACCOUNT : null, transfer ? null : PaymentMethod.CASH, ID, taxType);
        var event = read(voided ? MoneyMovementEvent.voided(NOW, values) : MoneyMovementEvent.recorded(NOW, values),
            MoneyMovementEvent.class);
        var data = event.data();
        String counterpart = switch (data.type()) {
            case INTERNAL_TRANSFER -> money(data.destinationAccountId());
            case INCOME, EXPENSE -> data.taxType() == null ? "account of " + data.category() : "2.3 " + data.taxType();
        };
        var entry = new Entry().add(counterpart, data.amount()).subtract(money(data.accountId()), data.amount());
        if (data.type() == MoneyMovementEvent.Type.INCOME) entry.reversed();
        return event.eventType().equals(MoneyMovementEvent.VOIDED_EVENT_TYPE) ? entry.reversed() : entry;
    }

    @Test
    void theManualMovementsAndTheirVoiding() {
        assertEntry(movement(MoneyMovementEvent.Type.INTERNAL_TRANSFER, null, null, false), "MONEY " + OTHER_ACCOUNT, "500.00",
            MONEY, "-500.00");
        assertEntry(movement(MoneyMovementEvent.Type.INCOME, "LOAN_RECEIVED", null, false), MONEY, "500.00",
            "account of LOAN_RECEIVED", "-500.00");
        assertEntry(movement(MoneyMovementEvent.Type.EXPENSE, "BANK_FEES", null, false), "account of BANK_FEES", "500.00",
            MONEY, "-500.00");
        assertEntry(movement(MoneyMovementEvent.Type.EXPENSE, "TAX_PAYMENT", MoneyMovementEvent.TaxType.IR17, false), "2.3 IR17",
            "500.00", MONEY, "-500.00");
        assertEntry(movement(MoneyMovementEvent.Type.EXPENSE, "TAX_PAYMENT", MoneyMovementEvent.TaxType.IR17, true), MONEY,
            "500.00", "2.3 IR17", "-500.00");
    }

    // === Support ===

    private static String money(UUID accountId) {
        return "MONEY " + accountId;
    }

    /** As the consumer receives it. */
    private static <T> T read(T event, Class<T> type) {
        return JSON.readValue(JSON.writeValueAsString(event), type);
    }

    private static void assertEntry(Entry entry, String... accountsAndAmounts) {
        var expected = new TreeMap<String, BigDecimal>();
        for (int index = 0; index < accountsAndAmounts.length; index += 2) {
            expected.put(accountsAndAmounts[index], new BigDecimal(accountsAndAmounts[index + 1]));
        }
        assertEquals(expected, entry.lines());
        assertEquals(0, entry.lines().values().stream().reduce(BigDecimal.ZERO, BigDecimal::add).signum(), "unbalanced");
    }

    private static final class Entry {

        private final Map<String, BigDecimal> amounts = new TreeMap<>();

        Entry add(String account, String amount) {
            amounts.merge(account, new BigDecimal(amount), BigDecimal::add);
            return this;
        }

        Entry subtract(String account, String amount) {
            amounts.merge(account, new BigDecimal(amount).negate(), BigDecimal::add);
            return this;
        }

        Entry reversed() {
            amounts.replaceAll((account, amount) -> amount.negate());
            return this;
        }

        Entry plus(Entry other) {
            var sum = new Entry();
            amounts.forEach((account, amount) -> sum.add(account, amount.toPlainString()));
            other.amounts.forEach((account, amount) -> sum.add(account, amount.toPlainString()));
            return sum;
        }

        Map<String, BigDecimal> lines() {
            var moved = new TreeMap<>(amounts);
            moved.values().removeIf(amount -> amount.signum() == 0);
            return moved;
        }
    }
}
