package com.sanigest.purchasing.dtos.view;

import com.sanigest.purchasing.enums.category.WithholdingConcept;

import java.math.BigDecimal;
import java.time.LocalDate;

/** A concept's percentage from {@code validFrom}, until the next row of the same concept. */
public record WithholdingRate(WithholdingConcept concept, LocalDate validFrom, BigDecimal rate) {}
