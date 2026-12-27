package com.sanigest.billing.repository;

import jakarta.persistence.EntityManager;

import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Correlativo de recibos por empresa ({@code REC-000001}, con el prefijo de su configuración) en {@code payment_sequences} (db/receivables.sql). Mismo
 * mecanismo atómico que {@link InvoiceNumberSequence}: si la transacción se revierte, el número no se consume. El índice
 * único {@code uk_invoice_payments_company_number} es la garantía final. Cambiar el
 * prefijo no reinicia el correlativo.
 */
@Repository
public class PaymentNumberSequence {

    private final EntityManager entityManager;

    public PaymentNumberSequence(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    /** Debe ejecutarse en la transacción del cobro. */
    @Transactional(propagation = Propagation.MANDATORY)
    public String next(long companyId, String prefix) {
        Number value = (Number) entityManager.createNativeQuery("""
                INSERT INTO payment_sequences (company_id, last_value) VALUES (:companyId, 1)
                ON CONFLICT (company_id) DO UPDATE SET last_value = payment_sequences.last_value + 1
                RETURNING last_value""")
            .setParameter("companyId", companyId)
            .getSingleResult();
        return prefix + String.format("%06d", value.longValue());
    }
}
