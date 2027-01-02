package com.sanigest.purchasing.policy;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.purchasing.dtos.command.CashPayment;
import com.sanigest.purchasing.dtos.command.ReceptionLineCommand;
import com.sanigest.purchasing.dtos.command.RegisterSupplierNoteCommand;
import com.sanigest.purchasing.entity.embeddable.AddedTaxes;
import com.sanigest.purchasing.enums.type.SupplierNoteKind;
import com.sanigest.purchasing.enums.type.SupplierPaymentMethod;
import com.sanigest.validation.ValidationErrors;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class SupplierNotePolicyTest {

    private static final UUID ID = UUID.fromString("a1b2c3d4-e5f6-4a7b-8c9d-0e1f2a3b4c5d");
    private static final CashPayment NONE = new CashPayment(null, null, null);

    private static String errors(SupplierNoteKind kind, String ncf, String goods, String itbis, CashPayment settlement,
            ReceptionLineCommand... returned) {
        var errors = new ValidationErrors();
        SupplierNotePolicy.validate(new RegisterSupplierNoteCommand(10, ID, 0, kind, ncf, LocalDate.of(2026, 3, 10),
            "Dañada", new BigDecimal(goods), BigDecimal.ZERO, new BigDecimal(itbis), AddedTaxes.NONE, List.of(returned),
            settlement, ID, null, false),
            errors);
        return errors.hasErrors() ? errors.details() : "";
    }

    @Test
    void theNcfMustBeOfTheSeriesOfItsKind() {
        for (String ncf : List.of("B0400000001", "E340000000001")) {
            assertEquals("", errors(SupplierNoteKind.CREDIT, ncf, "100", "18", NONE));
            assertTrue(errors(SupplierNoteKind.DEBIT, ncf, "100", "18", NONE).startsWith("ncf: ncfPrefix("));
        }
        assertEquals("", errors(SupplierNoteKind.DEBIT, "B0300000001", "100", "18", NONE));
        assertTrue(errors(SupplierNoteKind.CREDIT, "B0100000001", "100", "18", NONE).startsWith("ncf: "));
        assertTrue(errors(SupplierNoteKind.CREDIT, "B04", "100", "18", NONE).startsWith("ncf: invalid"));
    }

    @Test
    void amountsArePositiveWithAtMost18PercentOfItbisPlusTheRoundingOfTheSupplier() {
        assertEquals("", errors(SupplierNoteKind.CREDIT, "B0400000001", "100", "19.00", NONE));
        assertEquals("itbis: " + SupplierNotePolicy.ITBIS_OVER_RATE,
            errors(SupplierNoteKind.CREDIT, "B0400000001", "100", "19.01", NONE));
        assertTrue(errors(SupplierNoteKind.CREDIT, "B0400000001", "0", "0", NONE).startsWith("goodsAmount: "));
        assertTrue(errors(SupplierNoteKind.CREDIT, "B0400000001", "-1", "0", NONE).startsWith("goodsAmount: "));
    }

    @Test
    void onlyACreditNoteReturnsGoodsAndEachProductOnce() {
        var line = new ReceptionLineCommand(ID, BigDecimal.ONE);
        assertEquals("", errors(SupplierNoteKind.CREDIT, "B0400000001", "100", "18", NONE, line));
        assertEquals("returned: " + SupplierNotePolicy.ONLY_CREDIT,
            errors(SupplierNoteKind.DEBIT, "B0300000001", "100", "18", NONE, line));
        assertEquals("returned[1].productId: " + SupplierNotePolicy.REPEATED,
            errors(SupplierNoteKind.CREDIT, "B0400000001", "100", "18", NONE, line, line));
    }

    @Test
    void aTransferNeedsItsReference() {
        assertTrue(errors(SupplierNoteKind.CREDIT, "B0400000001", "100", "18",
            new CashPayment(SupplierPaymentMethod.TRANSFER, ID, null)).startsWith("paymentReference: "));
    }
}
