package com.sanigest.contract.audit.event;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.contract.audit.event.DocumentAuditedEvent.Action;
import com.sanigest.contract.audit.event.DocumentAuditedEvent.Change;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;

class DocumentSnapshotTest {

    @Test
    void tellsOnlyWhatChangedInTheOrderOfTheFields() {
        var before = new DocumentSnapshot().with("total", new BigDecimal("50000.00")).with("customer", "Ana")
            .with("dueDate", LocalDate.of(2027, 1, 15)).with("status", Action.CREATED).with("notes", null);
        var after = new DocumentSnapshot().with("total", new BigDecimal("45000.00")).with("customer", "Ana")
            .with("dueDate", LocalDate.of(2027, 1, 20)).with("status", Action.ISSUED).with("notes", "Entregar en la tarde");
        assertEquals(List.of(
            new Change("total", "50000.00", "45000.00"),
            new Change("dueDate", "2027-01-15", "2027-01-20"),
            new Change("status", "CREATED", "ISSUED"),
            new Change("notes", null, "Entregar en la tarde")), before.changesTo(after));
    }

    @Test
    void savingWithoutChangingAnythingIsNotAChange() {
        var before = new DocumentSnapshot().with("price", new BigDecimal("10")).with("notes", null);
        var after = new DocumentSnapshot().with("price", new BigDecimal("10.00")).with("notes", "  ");
        assertEquals(List.of(), before.changesTo(after));
    }

    @Test
    void aNewDocumentTellsWhatItWasCreatedWith() {
        assertEquals(List.of(new Change("name", null, "Tinta")),
            DocumentSnapshot.empty().changesTo(new DocumentSnapshot().with("name", "Tinta").with("barcode", null)));
    }

    @Test
    void personalAndBankDataDoNotTravel() {
        var before = new DocumentSnapshot().withHidden("email", "ana@example.com").withMasked("accountNumber", "9601234567")
            .withMasked("shortNumber", "12345");
        var after = new DocumentSnapshot().withHidden("email", "eva@example.com").withMasked("accountNumber", "9607654321")
            .withMasked("shortNumber", "54321");
        assertEquals(List.of(new Change("email", null, null), new Change("accountNumber", "****4567", "****4321"),
            new Change("shortNumber", "****", "****")), before.changesTo(after));
        assertEquals(List.of(), before.changesTo(before));
    }

    @Test
    void anOptionalAmountIsNotToldAsZero() {
        var snapshot = new DocumentSnapshot().withPositive("discount", new BigDecimal("0.00")).withPositive("legalTip", null)
            .withPositive("otherTaxes", new BigDecimal("12.50"));
        assertEquals(List.of(new Change("otherTaxes", null, "12.50")), DocumentSnapshot.empty().changesTo(snapshot));
    }

    @Test
    void removingALineDoesNotChangeTheOthers() {
        var before = new DocumentSnapshot().withLine("lines", "p1", new LineDescription("Silla"))
            .withLine("lines", "p2", new LineDescription("Mesa")).withLine("lines", "p2", new LineDescription("Mesa rota"));
        var after = new DocumentSnapshot().withLine("lines", "p2", new LineDescription("Mesa"));
        assertEquals(List.of(new Change("lines.p1", "Silla", null), new Change("lines.p2.2", "Mesa rota", null)),
            before.changesTo(after));
    }

    @Test
    void aFieldIsAddedOnce() {
        var snapshot = new DocumentSnapshot().with("total", 1);
        assertThrows(IllegalArgumentException.class, () -> snapshot.with("total", 2));
    }
}
