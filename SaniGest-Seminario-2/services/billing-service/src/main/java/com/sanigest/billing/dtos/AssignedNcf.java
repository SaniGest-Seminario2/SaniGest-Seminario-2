package com.sanigest.billing.dtos;

import java.time.LocalDate;

/** @param expiresOn vencimiento de la secuencia; {@code null} si no vence */
public record AssignedNcf(String value, LocalDate expiresOn) {}
