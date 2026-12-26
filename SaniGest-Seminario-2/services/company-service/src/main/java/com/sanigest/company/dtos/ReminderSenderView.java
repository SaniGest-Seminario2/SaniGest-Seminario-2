package com.sanigest.company.dtos;

/** Quién firma los recordatorios de cobro automáticos de una empresa. */
public record ReminderSenderView(String displayName, String email, String taxId) {}
