package com.sanigest.validation.utils.export;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.charset.StandardCharsets;
import java.util.List;

import org.junit.jupiter.api.Test;

class CsvWriterTest {

    @Test
    void quotesEverythingAndNeutralizesFormulasButNotNumbers() {
        var csv = new String(CsvWriter.of(List.of(List.of("Año", "b"), List.of("-2.50", "-2+3"),
            List.of("=A1", "say \"hi\""))),
            StandardCharsets.UTF_8);
        assertEquals("\uFEFF\"Año\";\"b\"\r\n\"-2.50\";\"'-2+3\"\r\n\"'=A1\";\"say \"\"hi\"\"\"", csv);
    }
}
