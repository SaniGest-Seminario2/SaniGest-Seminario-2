package com.sanigest.billing.dtos.view;

import java.time.LocalDate;

/** @param expiresOn expiry of the sequence; {@code null} if it does not expire */
public record AssignedNcf(String value, LocalDate expiresOn) {}
