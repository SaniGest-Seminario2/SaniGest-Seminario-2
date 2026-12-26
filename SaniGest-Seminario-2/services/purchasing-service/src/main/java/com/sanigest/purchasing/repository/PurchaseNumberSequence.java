package com.sanigest.purchasing.repository;

import jakarta.persistence.EntityManager;

import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Correlativo por empresa ({@code CMP-000001}) en la tabla {@code purchase_sequences} (db/purchases.sql). Un único
 * {@code INSERT ... ON CONFLICT DO UPDATE ... RETURNING}: atómico, y la fila queda bloqueada hasta el commit, así que
 * dos altas simultáneas de la misma empresa no reciben el mismo número. Si la transacción se revierte, el número no
 * se consume. El índice único {@code uk_purchases_company_own_number} es la garantía final.
 */
@Repository
public class PurchaseNumberSequence {

    static final String PREFIX = "CMP-";

    private final EntityManager entityManager;

    public PurchaseNumberSequence(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    /** Debe ejecutarse en la transacción del alta. */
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
