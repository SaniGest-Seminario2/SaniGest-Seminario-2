package com.sanigest.billing.repository;

import jakarta.persistence.EntityManager;

import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Correlativo de cotizaciones por empresa; mismo mecanismo que {@link InvoiceNumberSequence}. Cambiar el prefijo no
 * reinicia el correlativo: dos cotizaciones nunca comparten la parte numérica.
 */
@Repository
public class QuoteNumberSequence {

    private final EntityManager entityManager;

    public QuoteNumberSequence(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    /** Debe ejecutarse en la transacción del alta. */
    @Transactional(propagation = Propagation.MANDATORY)
    public String next(long companyId, String prefix) {
        Number value = (Number) entityManager.createNativeQuery("""
                INSERT INTO quote_sequences (company_id, last_value) VALUES (:companyId, 1)
                ON CONFLICT (company_id) DO UPDATE SET last_value = quote_sequences.last_value + 1
                RETURNING last_value""")
            .setParameter("companyId", companyId)
            .getSingleResult();
        return prefix + String.format("%06d", value.longValue());
    }
}
