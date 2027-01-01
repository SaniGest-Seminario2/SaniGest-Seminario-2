package com.sanigest.billing.utils.matcher;

import com.sanigest.billing.utils.calculator.InvoiceCalculator;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.stream.Collectors;

/**
 * Proposes which movement corresponds to each statement line. It only matches identical amounts and only when there is no
 * doubt: the line has a single candidate and that candidate, a single line. What is ambiguous is left for a person.
 */
public final class ReconciliationMatcher {

    /** A check or a transfer may take a while to appear at the bank. */
    public static final int DAYS_BEFORE = 30;
    /** The movement may be recorded a few days after it happens at the bank. */
    public static final int DAYS_AFTER = 5;
    private static final int CLOSE_DAYS = 3;
    private static final int MIN_REFERENCE = 4;

    private ReconciliationMatcher() {}

    /** A line or a movement. {@code amount}: signed, from the account's point of view. {@code reference} may be {@code null}. */
    public record Item(UUID id, LocalDate date, BigDecimal amount, String reference) {}

    /** @return line id → movement id. From the safest match to the least safe: reference, same day, near, window */
    public static Map<UUID, UUID> suggest(List<Item> lines, List<Item> movements) {
        Map<BigDecimal, List<Item>> byAmount = movements.stream()
            .collect(Collectors.groupingBy(item -> InvoiceCalculator.roundToCents(item.amount())));
        var pendingLines = new ArrayList<>(lines);
        var result = new LinkedHashMap<UUID, UUID>();
        var taken = new HashSet<UUID>();
        List<BiPredicate<Item, Item>> levels = List.of(
            ReconciliationMatcher::sameReference,
            (line, movement) -> line.date().equals(movement.date()),
            (line, movement) -> Math.abs(ChronoUnit.DAYS.between(line.date(), movement.date())) <= CLOSE_DAYS,
            (line, movement) -> true);
        for (var level : levels) {
            var candidates = new LinkedHashMap<UUID, List<UUID>>();
            var uses = new HashMap<UUID, Integer>();
            for (var line : pendingLines) {
                var found = byAmount.getOrDefault(InvoiceCalculator.roundToCents(line.amount()), List.of()).stream()
                    .filter(item -> inWindow(line, item) && level.test(line, item)).map(Item::id).toList();
                candidates.put(line.id(), found);
                found.forEach(id -> uses.merge(id, 1, Integer::sum));
            }
            candidates.forEach((lineId, found) -> {
                if (found.size() == 1 && uses.get(found.getFirst()) == 1) {
                    result.put(lineId, found.getFirst());
                    taken.add(found.getFirst());
                }
            });
            pendingLines.removeIf(line -> result.containsKey(line.id()));
            byAmount.replaceAll((amount, items) -> items.stream().filter(item -> !taken.contains(item.id())).toList());
        }
        return result;
    }

    private static boolean inWindow(Item line, Item movement) {
        return !movement.date().isBefore(line.date().minusDays(DAYS_BEFORE))
            && !movement.date().isAfter(line.date().plusDays(DAYS_AFTER));
    }

    private static boolean sameReference(Item line, Item movement) {
        String reference = referenceKey(line.reference());
        return reference != null && reference.equals(referenceKey(movement.reference()));
    }

    /** {@code "TRF-000451823"} and {@code "451823"} are the same. {@code null} if it is too short to distinguish anything. */
    private static String referenceKey(String reference) {
        if (reference == null) return null;
        String digits = reference.replaceAll("[^0-9]", "").replaceFirst("^0+", "");
        String key = digits.length() >= MIN_REFERENCE ? digits
            : reference.replaceAll("[^\\p{L}\\p{N}]", "").toUpperCase(Locale.ROOT);
        return key.length() >= MIN_REFERENCE ? key : null;
    }
}
