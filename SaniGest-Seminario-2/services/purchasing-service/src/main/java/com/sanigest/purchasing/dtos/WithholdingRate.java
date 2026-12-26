package com.sanigest.purchasing.dtos;

import com.sanigest.purchasing.enums.WithholdingConcept;

import java.math.BigDecimal;
import java.time.LocalDate;

/** Porcentaje de un concepto desde {@code validFrom}, hasta la siguiente fila del mismo concepto. */
public record WithholdingRate(WithholdingConcept concept, LocalDate validFrom, BigDecimal rate) {}
