package com.sanigest.catalog.inventory.mappers;

import static com.sanigest.catalog.utils.ContractValues.amount;
import static com.sanigest.catalog.utils.ContractValues.orEmpty;
import static com.sanigest.catalog.utils.ContractValues.quantity;
import static com.sanigest.catalog.utils.ContractValues.unitCost;

import com.sanigest.catalog.inventory.dtos.Kardex;
import com.sanigest.validation.Csv;
import com.sanigest.validation.LanguageTexts;

import java.util.ArrayList;
import java.util.List;

/**
 * CSV of the Kardex, with the texts of the screen in the reader's language: the balance before the range and each movement.
 * Without permission to see the costs, their columns do not exist.
 */
final class KardexCsv {

    private static final LanguageTexts TEXTS = LanguageTexts.load("kardex");

    private KardexCsv() {}

    static byte[] of(Kardex kardex, String language) {
        var rows = new ArrayList<List<String>>();
        rows.add(row(kardex, texts(language, "csvHeaders"), texts(language, "csvCostHeaders")));
        rows.add(row(kardex, List.of("", TEXTS.text(language, "opening"), "", "", "", "", "", quantity(kardex.opening().quantity()),
            "", ""), List.of("", "", "", amount(kardex.opening().value()))));
        for (var e : kardex.page().items()) {
            boolean in = e.quantity().signum() > 0;
            String units = e.quantity().signum() == 0 ? "" : quantity(e.quantity().abs());
            rows.add(row(kardex, List.of(e.date().toString(), TEXTS.text(language, "movement_" + e.kind()),
                    orEmpty(e.document().number()), orEmpty(e.document().partNumber()), e.warehouseCode(), in ? units : "",
                    in ? "" : units, quantity(e.balance().quantity()), quantity(e.missing()), orEmpty(e.notes())),
                List.of(unitCost(e.unitCost()), amount(e.value()), amount(e.costDifference()), amount(e.balance().value()))));
        }
        return Csv.of(rows);
    }

    private static List<String> texts(String language, String key) {
        return List.of(TEXTS.text(language, key).split("\\|"));
    }

    private static List<String> row(Kardex kardex, List<String> fields, List<String> costs) {
        if (!kardex.costs()) return fields;
        var all = new ArrayList<>(fields);
        all.addAll(costs);
        return all;
    }
}
