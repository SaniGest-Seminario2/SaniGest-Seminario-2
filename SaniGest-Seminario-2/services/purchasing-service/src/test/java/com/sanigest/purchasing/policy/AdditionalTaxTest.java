package com.sanigest.purchasing.policy;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.sanigest.purchasing.dtos.AdditionalTax;
import com.sanigest.purchasing.entity.AddedTaxes;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.Test;

/** Tabla I del formato e-CF de la DGII. */
class AdditionalTaxTest {

    private static AddedTaxes classify(String... codes) {
        return AdditionalTax.classify(List.of(codes).stream().map(c -> new AdditionalTax(c, BigDecimal.ONE)).toList());
    }

    private static AddedTaxes taxes(int selective, int other, int tip) {
        return new AddedTaxes(new BigDecimal(selective + ".00"), new BigDecimal(other + ".00"), new BigDecimal(tip + ".00"));
    }

    @Test
    void eachCodeGoesToItsColumnOfThe606() {
        assertEquals(taxes(0, 0, 1), classify("001"));
        // CDT, primera placa y un código que la tabla no tiene.
        for (String code : List.of("002", "005", "040", "X")) assertEquals(taxes(0, 1, 0), classify(code), code);
        // Seguros, telecomunicaciones, alcohol (específico y ad valorem) y tabaco.
        for (String code : List.of("003", "004", "006", "022", "023", "039")) assertEquals(taxes(1, 0, 0), classify(code), code);
        assertEquals(taxes(2, 1, 1), classify("001", "002", "004", "006"));
        assertEquals(AddedTaxes.NONE, classify());
    }
}
