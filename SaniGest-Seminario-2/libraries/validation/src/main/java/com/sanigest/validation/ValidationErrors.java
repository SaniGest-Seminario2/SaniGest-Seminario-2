package com.sanigest.validation;

import jakarta.validation.Validator;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

/** Collects validation problems without depending on a transport or application framework. */
public final class ValidationErrors {
    private final Map<String, String> errors = new TreeMap<>();
    private final Set<String> invalidEnums = new java.util.HashSet<>();
    private final Set<String> requiredFields = new java.util.HashSet<>();

    public <T extends Enum<T>> T parseEnum(Class<T> type, String value, String field) {
        if (value == null || value.isBlank()) return null;
        try {
            return Enum.valueOf(type, value);
        } catch (IllegalArgumentException exception) {
            errors.put(field, "invalidValueList(values=" + Arrays.toString(type.getEnumConstants()) + ")");
            invalidEnums.add(field);
            return null;
        }
    }

    public <T> void validate(Validator validator, T value, String... ignoredFields) {
        Set<String> ignored = Set.of(ignoredFields);
        for (var violation : validator.validate(value)) {
            String field = violation.getPropertyPath().toString();
            if (ignored.contains(field) || invalidEnums.contains(field)) continue;
            var annotation = violation.getConstraintDescriptor().getAnnotation();
            boolean required = annotation instanceof NotNull || annotation instanceof NotBlank || annotation instanceof NotEmpty;
            if (required) {
                errors.put(field, violation.getMessage());
                requiredFields.add(field);
            } else if (!requiredFields.contains(field)) {
                errors.merge(field, violation.getMessage(), ValidationErrors::keepFirst);
            }
        }
    }

    /** Of two errors in one field, always the same one: that it is missing says more than its format. */
    private static String keepFirst(String left, String right) {
        if (left.equals("required") || right.equals("required")) return "required";
        return left.compareTo(right) <= 0 ? left : right;
    }

    /** Adds a cross-field rule's error; it does not replace one already detected on that field. */
    public void reject(String field, String message) {
        errors.putIfAbsent(field, message);
    }

    public boolean hasErrors() { return !errors.isEmpty(); }

    public String details() {
        return errors.entrySet().stream().map(entry -> entry.getKey() + ": " + entry.getValue())
            .collect(Collectors.joining("; "));
    }
}
