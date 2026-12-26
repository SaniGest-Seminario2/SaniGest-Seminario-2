package com.sanigest.billing.dtos;

import java.util.List;

/**
 * Recordatorios de cobro automáticos de una empresa.
 *
 * @param days     días respecto del vencimiento (negativos, antes); vacío si están desactivados
 * @param included si su plan los incluye: si no, no se envían aunque haya días elegidos
 */
public record ReminderSchedule(List<Integer> days, boolean included) {}
