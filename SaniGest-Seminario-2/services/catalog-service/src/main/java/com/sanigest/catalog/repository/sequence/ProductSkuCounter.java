package com.sanigest.catalog.repository.sequence;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Numbering of the generated SKUs: one counter per company, shared by products and services (table
 * {@code product_sku_counters}). The {@code UPSERT} locks the row until the end of the transaction, so two
 * simultaneous creations never get the same number; if the transaction is undone, the number is not lost.
 */
@Repository
public class ProductSkuCounter {

    private static final String NEXT = """
        INSERT INTO product_sku_counters (company_id, last_number) VALUES (?, 1)
        ON CONFLICT (company_id) DO UPDATE SET last_number = product_sku_counters.last_number + 1
        RETURNING last_number
        """;

    private final JdbcTemplate jdbc;

    public ProductSkuCounter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public long next(long companyId) {
        return jdbc.queryForObject(NEXT, Long.class, companyId);
    }
}
