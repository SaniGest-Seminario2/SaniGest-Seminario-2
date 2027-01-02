package com.sanigest.billing.dtos.view;

import java.util.List;

/**
 * A company's automatic payment reminders.
 *
 * @param days     days relative to the due date (negative, before); empty if they are off
 * @param included whether its plan includes them: if not, they are not sent even if days are chosen
 */
public record ReminderSchedule(List<Integer> days, boolean included) {}
