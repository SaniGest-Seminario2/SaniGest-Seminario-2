package com.sanigest.purchasing.dtos.summary;

import java.math.BigDecimal;

/**
 * Sums of the <b>registered documents</b> that match the filter (not only the page; never drafts): total by type,
 * outstanding balance, paid ({@code total − balance}) and grand total.
 */
public record PurchaseTotals(
    BigDecimal purchases,
    BigDecimal expenses,
    BigDecimal assets,
    BigDecimal outstanding,
    BigDecimal paid,
    BigDecimal total
) {}
