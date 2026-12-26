package com.sanigest.billing.dtos;

import java.math.BigDecimal;
import java.time.LocalDate;

/** Recordatorio de cobro enviado: a qué correo, cuántas cuentas lleva y cuánto suman. SENSIBLE: no se registra. */
public record SentReminder(String recipientEmail, int documents, BigDecimal total, LocalDate sentOn) {

    @Override
    public String toString() {
        return "SentReminder[documents=" + documents + ", sentOn=" + sentOn + "]";
    }
}
