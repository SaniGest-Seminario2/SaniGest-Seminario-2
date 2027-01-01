package com.sanigest.gateway.dtos.receivable;

/** Payment reminder sent. SENSITIVE: it carries the customer's email. */
public record SentReminderBody(String recipientEmail, int documents, String total, String sentOn) {}
