package com.sanigest.purchasing.repository;

import jakarta.persistence.EntityManager;

import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Sequence per company ({@code CMP-000001}) in the {@code purchase_sequences} table (db/purchases.sql). A single
 * {@code INSERT ... ON CONFLICT DO UPDATE ... RETURNING}: atomic, and the row stays locked until the commit, so two
 * simultaneous creations in the same company do not get the same number. If the transaction is rolled back, the
 * number is not consumed. The unique index {@code uk_purchases_company_own_number} is the final guarantee.
 */
@Repository
public class PurchaseNumberSequence {

    static final String PREFIX = "CMP-";

    private final EntityManager entityManager;

    public PurchaseNumberSequence(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    /** It must run in the creation's transaction. */
    @Transactional(propagation = Propagation.MANDATORY)
    public String next(long companyId) {
        Number value = (Number) entityManager.createNativeQuery("""
                INSERT INTO purchase_sequences (company_id, last_value) VALUES (:companyId, 1)
                ON CONFLICT (company_id) DO UPDATE SET last_value = purchase_sequences.last_value + 1
                RETURNING last_value""")
            .setParameter("companyId", companyId)
            .getSingleResult();
        return format(value.longValue());
    }

    static String format(long value) {
        return PREFIX + String.format("%06d", value);
    }
}
