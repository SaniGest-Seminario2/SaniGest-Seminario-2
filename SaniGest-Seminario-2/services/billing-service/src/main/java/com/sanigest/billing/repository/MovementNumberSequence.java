package com.sanigest.billing.repository;

import jakarta.persistence.EntityManager;

import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Correlativo de movimientos manuales por empresa ({@code MOV-000001}) en {@code movement_sequences}
 * (db/movements.sql). Mismo mecanismo atómico que {@link PaymentNumberSequence}: si la transacción se revierte, el
 * número no se consume. El índice único {@code uk_manual_movements_company_number} es la garantía final.
 */
@Repository
public class MovementNumberSequence {

    static final String PREFIX = "MOV-";

    private final EntityManager entityManager;

    public MovementNumberSequence(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    /** Debe ejecutarse en la transacción del registro. */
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
