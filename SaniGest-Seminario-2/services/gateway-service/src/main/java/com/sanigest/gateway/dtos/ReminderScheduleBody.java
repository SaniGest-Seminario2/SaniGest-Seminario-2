package com.sanigest.gateway.dtos;

import java.util.List;

/** Recordatorios de cobro automáticos: días respecto del vencimiento (vacío, desactivados) y si el plan los incluye. */
public record ReminderScheduleBody(List<Integer> days, boolean included) {}
