package com.sanigest.purchasing.repository;

import jakarta.persistence.EntityManager;

import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Correlativo de comprobantes de pago por empresa ({@code PAG-000001}) en {@code supplier_payment_sequences}
 * (db/payables.sql). Mismo mecanismo atómico que {@link PurchaseNumberSequence}: si la transacción se revierte, el
 * número no se consume. El índice único {@code uk_purchase_payments_company_number} es la garantía final.
 */
@Repository
public class SupplierPaymentNumberSequence {

    static final String PREFIX = "PAG-";

    private final EntityManager entityManager;

    public SupplierPaymentNumberSequence(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    /** Debe ejecutarse en la transacción del pago. */
    @Transactional(propagation = Propagation.MANDATORY)
    public String next(long companyId) {
        Number value = (Number) entityManager.createNativeQuery("""
                INSERT INTO supplier_payment_sequences (company_id, last_value) VALUES (:companyId, 1)
                ON CONFLICT (company_id) DO UPDATE SET last_value = supplier_payment_sequences.last_value + 1
                RETURNING last_value""")
            .setParameter("companyId", companyId)
            .getSingleResult();
        return format(value.longValue());
    }

    static String format(long value) {
        return PREFIX + String.format("%06d", value);
    }
}
