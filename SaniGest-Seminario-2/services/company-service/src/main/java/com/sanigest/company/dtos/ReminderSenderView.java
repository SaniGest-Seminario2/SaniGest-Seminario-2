package com.sanigest.company.dtos;

/** Who signs a company's automatic payment reminders. */
public record ReminderSenderView(String displayName, String email, String taxId, String language) {}
