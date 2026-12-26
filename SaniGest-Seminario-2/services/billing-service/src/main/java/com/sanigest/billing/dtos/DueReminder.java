package com.sanigest.billing.dtos;

import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

/**
 * Cuentas de un cliente a las que les toca un recordatorio automático.
 *
 * @param accounts cuenta → el día en que le tocaba. Si ya se recordó ese día o después, no se repite
 */
public record DueReminder(UUID customerId, Map<UUID, LocalDate> accounts) {}
