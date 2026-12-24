package com.sanigest.purchasing.repository;

import jakarta.persistence.EntityManager;

import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Correlativo de recepciones por empresa ({@code RCP-000001}) en {@code purchase_reception_sequences}
 * (db/purchases.sql). Mismo mecanismo atómico que {@link PurchaseNumberSequence}. El índice único
 * {@code uk_purchase_receptions_company_number} es la garantía final.
 */
@Repository
public class ReceptionNumberSequence {

    static final String PREFIX = "RCP-";

    private final EntityManager entityManager;

    public ReceptionNumberSequence(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    /** Debe ejecutarse en la transacción de la recepción. */
    @Transactional(propagation = Propagation.MANDATORY)
    public String next(long companyId) {
        Number value = (Number) entityManager.createNativeQuery("""
                INSERT INTO purchase_reception_sequences (company_id, last_value) VALUES (:companyId, 1)
                ON CONFLICT (company_id) DO UPDATE SET last_value = purchase_reception_sequences.last_value + 1
                RETURNING last_value""")
            .setParameter("companyId", companyId)
            .getSingleResult();
        return PREFIX + String.format("%06d", value.longValue());
    }
}
