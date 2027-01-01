package com.sanigest.billing.repository;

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

    /** An invoice, a quote or a recurring invoice mentions it, drafts included. A credit note is always of an invoice. */
    public boolean isInUse(long companyId, UUID productId) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM invoices i JOIN invoice_lines l ON l.invoice_id = i.id
                               WHERE i.company_id = :companyId AND l.product_id = :productId)
                    OR EXISTS (SELECT 1 FROM quotes q JOIN quote_lines l ON l.quote_id = q.id
                               WHERE q.company_id = :companyId AND l.product_id = :productId)
                    OR EXISTS (SELECT 1 FROM recurring_invoices r JOIN recurring_invoice_lines l ON l.recurring_invoice_id = r.id
                               WHERE r.company_id = :companyId AND l.product_id = :productId)
                """)
            .param("companyId", companyId)
            .param("productId", productId)
            .query(Boolean.class).single();
    }
}
