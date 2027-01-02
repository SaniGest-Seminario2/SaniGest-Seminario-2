package com.sanigest.gateway.dtos.receivable;

import com.sanigest.gateway.openapi.AllowedValues;

import java.util.List;

/** Automatic payment reminders: days relative to the due date (empty, turned off) and whether the plan includes them. */
public record ReminderScheduleBody(@AllowedValues({"-3", "0", "3", "7", "15", "30"}) List<Integer> days,
    boolean included) {}
