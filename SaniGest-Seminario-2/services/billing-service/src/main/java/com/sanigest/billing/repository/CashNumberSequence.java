package com.sanigest.billing.repository;

import jakarta.persistence.EntityManager;

import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Correlativos de caja por empresa en {@code cash_sequences} (db/cash.sql): turnos ({@code CAJ-000001}) y cobros en caja
 * ({@code RCJ-000001}). Mismo mecanismo atómico que {@link PaymentNumberSequence}: si la transacción se revierte, el
 * número no se consume. Los índices únicos por empresa son la garantía final.
 */
@Repository
public class CashNumberSequence {

    static final String SESSION_PREFIX = "CAJ-";
    static final String COLLECTION_PREFIX = "RCJ-";

    private final EntityManager entityManager;

    public CashNumberSequence(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public String nextSession(long companyId) {
        return SESSION_PREFIX + String.format("%06d", next(companyId, "SESSION"));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public String nextCollection(long companyId) {
        return COLLECTION_PREFIX + String.format("%06d", next(companyId, "COLLECTION"));
    }

    private long next(long companyId, String kind) {
        Number value = (Number) entityManager.createNativeQuery("""
                INSERT INTO cash_sequences (company_id, kind, last_value) VALUES (:companyId, :kind, 1)
                ON CONFLICT (company_id, kind) DO UPDATE SET last_value = cash_sequences.last_value + 1
                RETURNING last_value""")
            .setParameter("companyId", companyId)
            .setParameter("kind", kind)
            .getSingleResult();
        return value.longValue();
    }
}
