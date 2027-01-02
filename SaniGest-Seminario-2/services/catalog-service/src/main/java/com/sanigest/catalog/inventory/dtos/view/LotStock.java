package com.sanigest.catalog.inventory.dtos.view;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Units of a lot in a warehouse.
 *
 * @param expiresOn the last day on which it can be sold; {@code null} if it does not expire
 * @param reserved  set aside by invoices in progress
 */
public record LotStock(String lot, LocalDate expiresOn, BigDecimal onHand, BigDecimal reserved) {

    public BigDecimal free() {
        return onHand.subtract(reserved).max(BigDecimal.ZERO);
    }

    public boolean expired(LocalDate today) {
        return expiresOn != null && expiresOn.isBefore(today);
    }
}
