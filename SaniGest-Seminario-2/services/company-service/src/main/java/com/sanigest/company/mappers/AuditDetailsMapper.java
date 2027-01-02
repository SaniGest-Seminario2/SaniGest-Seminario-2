package com.sanigest.company.mappers;

import com.sanigest.company.dtos.view.AuditLogEntry.Change;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Turns the {@code key=value} pairs of {@code AuditEvent.getDetails()} into the changes of the audit log. The values are codes,
 * dates and numbers, never with a comma.
 */
public final class AuditDetailsMapper {

    /** They tie the record to the logs and to other rows; they say nothing to a person. */
    private static final Set<String> INTERNAL = Set.of("eventId", "version", "previousOwnerMembership", "newOwnerPreviousRole");

    private AuditDetailsMapper() {}

    public static List<Change> toChanges(String details) {
        if (details == null || details.isBlank()) return List.of();
        var changes = new ArrayList<Change>();
        String fromRole = null;
        for (String pair : details.split(",")) {
            int separator = pair.indexOf('=');
            if (separator < 1) continue;
            String key = pair.substring(0, separator);
            String value = pair.substring(separator + 1);
            if (INTERNAL.contains(key)) continue;
            switch (key) {
                case "fromRole" -> fromRole = value;
                case "toRole" -> changes.add(new Change("role", fromRole, value));
                // What was not there is written as the text "null".
                default -> changes.add(new Change(key, null, value.isEmpty() || value.equals("null") ? null : value));
            }
        }
        return List.copyOf(changes);
    }
}
