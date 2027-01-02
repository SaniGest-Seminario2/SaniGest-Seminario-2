package com.sanigest.billing.dtos.view;

import java.time.LocalDate;

/**
 * Receipt range of a series.
 *
 * @param next      next number to be issued
 * @param rangeEnd  last authorized number; {@code null} without a loaded range
 * @param expiresOn {@code null} if it does not expire
 */
public record FiscalSequence(String series, long next, Long rangeEnd, LocalDate expiresOn) {}
