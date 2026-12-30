package com.sanigest.billing.repository;

import jakarta.persistence.EntityManager;

import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Manual movement sequence per company ({@code MOV-000001}) in {@code movement_sequences} (db/movements.sql). Same
 * atomic mechanism as {@link PaymentNumberSequence}: if the transaction is rolled back, the number is not
 * consumed. The unique index {@code uk_manual_movements_company_number} is the final guarantee.
 */
@Repository
public class MovementNumberSequence {

    static final String PREFIX = "MOV-";

    private final EntityManager entityManager;

    public MovementNumberSequence(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    /** It must run in the record's transaction. */
    @Transactional(propagation = Propagation.MANDATORY)
    public String next(long companyId) {
        Number value = (Number) entityManager.createNativeQuery("""
                INSERT INTO movement_sequences (company_id, last_value) VALUES (:companyId, 1)
                ON CONFLICT (company_id) DO UPDATE SET last_value = movement_sequences.last_value + 1
                RETURNING last_value""")
            .setParameter("companyId", companyId)
            .getSingleResult();
        return PREFIX + String.format("%06d", value.longValue());
    }
}
