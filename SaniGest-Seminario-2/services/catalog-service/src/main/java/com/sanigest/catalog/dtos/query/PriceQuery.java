package com.sanigest.catalog.dtos.query;

import com.sanigest.catalog.enums.category.CustomerCategory;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

/**
 * @param customerCategory {@code null} without one
 * @param date             of the document
 * @param quantities       units of each item in the whole document
 */
public record PriceQuery(long companyId, UUID customerId, CustomerCategory customerCategory, LocalDate date,
        Map<UUID, BigDecimal> quantities) {

    public static final int MAX_LINES = 200;
}
