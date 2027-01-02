package com.sanigest.billing.exceptions;

import com.sanigest.billing.entity.ReminderSettings;

import java.util.stream.Collectors;

/** Errors of the collection reminder: a single text per situation, for whoever raises or maps them. */
public final class CollectionReminderErrors {

    public static final String NOT_IN_PLAN = "plan: remindersNotInPlan";
    public static final String NO_EMAIL = "customerId: customerWithoutEmail";
    public static final String INVALID_DAYS = "days: valueNotAllowedList(values=" + ReminderSettings.ALLOWED_DAYS.stream()
        .map(String::valueOf).collect(Collectors.joining(", ")) + ")";
    public static final String ALREADY_SENT = "invoiceId: reminderAlreadySent";
    public static final String NO_BALANCE = "invoiceId: noBalanceDue";

    private CollectionReminderErrors() {}
}
