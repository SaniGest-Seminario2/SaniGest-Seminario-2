package com.sanigest.catalog.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Numeración de los SKU generados: un contador por empresa, común a productos y servicios (tabla
 * {@code product_sku_counters}). El {@code UPSERT} bloquea la fila hasta el final de la transacción, así que dos altas
 * simultáneas nunca reciben el mismo número; si la transacción se deshace, el número no se pierde.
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
