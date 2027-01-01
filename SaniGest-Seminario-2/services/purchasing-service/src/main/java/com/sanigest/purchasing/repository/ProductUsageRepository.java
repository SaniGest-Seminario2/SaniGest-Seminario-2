package com.sanigest.purchasing.repository;

import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Which items of the catalog the documents mention. */
@Repository
public class ProductUsageRepository {

    private final JdbcClient jdbc;

    public ProductUsageRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** A purchase mentions it, drafts included. Receptions and supplier notes are always of a purchase. */
    public boolean isInUse(long companyId, UUID productId) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM purchases p JOIN purchase_lines l ON l.purchase_id = p.id
                               WHERE p.company_id = :companyId AND l.product_id = :productId)
                """)
            .param("companyId", companyId)
            .param("productId", productId)
            .query(Boolean.class).single();
    }
}
