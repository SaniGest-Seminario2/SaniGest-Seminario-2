package com.sanigest.gateway.dtos;

/** Recordatorio de cobro enviado. SENSIBLE: lleva el correo del cliente. */
public record SentReminderBody(String recipientEmail, int documents, String total, String sentOn) {}
