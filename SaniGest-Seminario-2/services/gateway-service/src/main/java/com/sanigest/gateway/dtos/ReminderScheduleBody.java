package com.sanigest.gateway.dtos;

import java.util.List;

/** Automatic payment reminders: days relative to the due date (empty, turned off) and whether the plan includes them. */
public record ReminderScheduleBody(List<Integer> days, boolean included) {}
