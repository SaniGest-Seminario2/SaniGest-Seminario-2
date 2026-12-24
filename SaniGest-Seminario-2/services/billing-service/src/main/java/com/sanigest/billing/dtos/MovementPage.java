package com.sanigest.billing.dtos;

/** Página de ingresos y egresos más el resumen del filtro completo. */
public record MovementPage<T>(PageResult<T> page, MovementSummary summary) {}
