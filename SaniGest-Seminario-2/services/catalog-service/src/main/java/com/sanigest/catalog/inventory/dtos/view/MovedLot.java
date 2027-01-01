package com.sanigest.catalog.inventory.dtos.view;

import java.math.BigDecimal;
import java.time.LocalDate;

/** Units of a lot in a movement of the history, signed like it. */
public record MovedLot(String lot, LocalDate expiresOn, BigDecimal quantity) {}
