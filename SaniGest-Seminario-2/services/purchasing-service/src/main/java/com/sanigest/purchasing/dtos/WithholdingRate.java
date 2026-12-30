package com.sanigest.purchasing.dtos;

import com.sanigest.purchasing.enums.WithholdingConcept;

import java.math.BigDecimal;
import java.time.LocalDate;

/** A concept's percentage from {@code validFrom}, until the next row of the same concept. */
public record WithholdingRate(WithholdingConcept concept, LocalDate validFrom, BigDecimal rate) {}
