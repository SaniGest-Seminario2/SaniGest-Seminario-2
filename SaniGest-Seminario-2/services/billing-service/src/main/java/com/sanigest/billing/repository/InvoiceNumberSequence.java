package com.sanigest.billing.repository;

import jakarta.persistence.EntityManager;

import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Internal sequence per company ({@code FAC-000001}) in the {@code invoice_sequences} table (db/invoices.sql). A single
 * {@code INSERT ... ON CONFLICT DO UPDATE ... RETURNING}: atomic, and the row stays locked until the commit, so two
 * simultaneous creations in the same company do not get the same number. If the transaction is rolled back, the number
 * is not consumed. The unique index {@code uk_invoices_company_own_number} is the final guarantee.
 */
@Repository
public class InvoiceNumberSequence {

    static final String PREFIX = "FAC-";

    private final EntityManager entityManager;

    public InvoiceNumberSequence(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    /** It must run in the creation's transaction. */
    @Transactional(propagation = Propagation.MANDATORY)
    public String next(long companyId) {
        Number value = (Number) entityManager.createNativeQuery("""
                INSERT INTO invoice_sequences (company_id, last_value) VALUES (:companyId, 1)
                ON CONFLICT (company_id) DO UPDATE SET last_value = invoice_sequences.last_value + 1
                RETURNING last_value""")
            .setParameter("companyId", companyId)
            .getSingleResult();
        return format(value.longValue());
    }

    static String format(long value) {
        return PREFIX + String.format("%06d", value);
    }
}
