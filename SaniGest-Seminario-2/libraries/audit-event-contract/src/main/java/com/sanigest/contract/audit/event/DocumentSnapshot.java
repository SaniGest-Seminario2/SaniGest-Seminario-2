package com.sanigest.contract.audit.event;

import com.sanigest.contract.audit.event.DocumentAuditedEvent.Change;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Fields of a document at one moment, by their stable code. Take one before the change and another one after it:
 * {@link #changesTo} returns only what is different, in the order in which the fields were added.
 */
public final class DocumentSnapshot {

    private static final int VISIBLE_DIGITS = 4;

    private enum Privacy { VISIBLE, MASKED, HIDDEN }

    private record Field(Object value, Privacy privacy) {}

    private final Map<String, Field> fields = new LinkedHashMap<>();

    /** What a document that does not exist yet, or no longer does, looks like. */
    public static DocumentSnapshot empty() {
        return new DocumentSnapshot();
    }

    public DocumentSnapshot with(String field, Object value) {
        return put(field, value, Privacy.VISIBLE);
    }

    /** An amount that the document may not have: 0.00 is not told. */
    public DocumentSnapshot withPositive(String field, BigDecimal amount) {
        return with(field, amount == null || amount.signum() == 0 ? null : amount);
    }

    /**
     * One field per line, by what it is about ({@code lines.<productId>}) and not by its position: removing the first line
     * does not change the others. The second one of the same {@code key} is {@code lines.<productId>.2}.
     *
     * @param group which lines of the document they are
     */
    public DocumentSnapshot withLine(String group, Object key, LineDescription line) {
        String first = group + "." + key;
        String field = first;
        for (int occurrence = 2; fields.containsKey(field); occurrence++) field = first + "." + occurrence;
        return with(field, line.toString());
    }

    /** Bank accounts and the like: only the last {@value #VISIBLE_DIGITS} characters travel. */
    public DocumentSnapshot withMasked(String field, String value) {
        return put(field, value, Privacy.MASKED);
    }

    /** Emails, phones and the like: it only says that they changed. */
    public DocumentSnapshot withHidden(String field, Object value) {
        return put(field, value, Privacy.HIDDEN);
    }

    /** Empty when nothing changed: then there is nothing to audit. */
    public List<Change> changesTo(DocumentSnapshot after) {
        var names = new LinkedHashSet<>(fields.keySet());
        names.addAll(after.fields.keySet());
        var changes = new ArrayList<Change>();
        for (String name : names) {
            var previous = fields.get(name);
            var next = after.fields.get(name);
            if (isSame(valueOf(previous), valueOf(next))) continue;
            changes.add(new Change(name, toText(previous), toText(next)));
        }
        return List.copyOf(changes);
    }

    private DocumentSnapshot put(String name, Object value, Privacy privacy) {
        Objects.requireNonNull(name, "name");
        if (fields.containsKey(name)) throw new IllegalArgumentException("Repeated field: " + name);
        // An empty text and nothing are the same to whoever reads it.
        fields.put(name, new Field(value instanceof String text && text.isBlank() ? null : value, privacy));
        return this;
    }

    private static Object valueOf(Field field) {
        return field == null ? null : field.value();
    }

    /** 10 and 10.00 are the same amount. */
    private static boolean isSame(Object before, Object after) {
        return before instanceof BigDecimal first && after instanceof BigDecimal second ? first.compareTo(second) == 0
            : Objects.equals(before, after);
    }

    private static String toText(Field field) {
        if (field == null || field.value() == null) return null;
        return switch (field.privacy()) {
            case HIDDEN -> null;
            case MASKED -> mask(field.value().toString());
            case VISIBLE -> switch (field.value()) {
                case BigDecimal number -> number.toPlainString();
                case Enum<?> code -> code.name();
                default -> field.value().toString();
            };
        };
    }

    private static String mask(String value) {
        // A short one would be told almost whole.
        return "****" + (value.length() <= VISIBLE_DIGITS * 2 ? "" : value.substring(value.length() - VISIBLE_DIGITS));
    }
}
