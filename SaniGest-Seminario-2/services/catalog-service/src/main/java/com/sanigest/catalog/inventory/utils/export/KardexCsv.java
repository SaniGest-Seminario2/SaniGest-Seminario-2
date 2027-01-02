package com.sanigest.catalog.inventory.utils.export;

import static com.sanigest.catalog.mappers.ContractValues.formatAmount;
import static com.sanigest.catalog.mappers.ContractValues.orEmpty;
import static com.sanigest.catalog.mappers.ContractValues.formatQuantity;
import static com.sanigest.catalog.mappers.ContractValues.unitCost;

import com.sanigest.catalog.inventory.dtos.view.Kardex;
import com.sanigest.validation.utils.export.CsvWriter;
import com.sanigest.validation.utils.text.LanguageTexts;

import java.util.ArrayList;
import java.util.List;

/**
 * CSV of the Kardex, with the texts of the screen in the reader's language: the balance before the range and each movement.
 * Without permission to see the costs, their columns do not exist.
 */
public final class KardexCsv {

    private static final LanguageTexts TEXTS = LanguageTexts.load("kardex");

    private KardexCsv() {}

    public static byte[] of(Kardex kardex, String language) {
        var rows = new ArrayList<List<String>>();
        rows.add(openingRow(kardex, textsFor(language, "csvHeaders"), textsFor(language, "csvCostHeaders")));
        rows.add(openingRow(kardex, List.of("", TEXTS.text(language, "opening"), "", "", "", "", "",
            formatQuantity(kardex.opening().quantity()),
            "", ""), List.of("", "", "", formatAmount(kardex.opening().value()))));
        for (var entry : kardex.page().items()) {
            boolean incoming = entry.quantity().signum() > 0;
            String units = entry.quantity().signum() == 0 ? "" : formatQuantity(entry.quantity().abs());
            rows.add(openingRow(kardex, List.of(entry.date().toString(),
                TEXTS.text(language, "movement_" + entry.kind()),
                    orEmpty(entry.document().number()), orEmpty(entry.document().partNumber()), entry.warehouseCode(),
                    incoming ? units : "",
                    incoming ? "" : units, formatQuantity(entry.balance().quantity()), formatQuantity(entry.missing()),
                    orEmpty(entry.notes())),
                List.of(unitCost(entry.unitCost()), formatAmount(entry.value()), formatAmount(entry.costDifference()),
                    formatAmount(entry.balance().value()))));
        }
        return CsvWriter.of(rows);
    }

    private static List<String> textsFor(String language, String key) {
        return List.of(TEXTS.text(language, key).split("\\|"));
    }

    private static List<String> openingRow(Kardex kardex, List<String> fields, List<String> costs) {
        if (!kardex.costs()) return fields;
        var all = new ArrayList<>(fields);
        all.addAll(costs);
        return all;
    }
}
