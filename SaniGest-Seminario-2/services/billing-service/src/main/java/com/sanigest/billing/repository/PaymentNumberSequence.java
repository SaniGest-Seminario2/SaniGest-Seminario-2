package com.sanigest.billing.repository;

import jakarta.persistence.EntityManager;

import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Receipt sequence per company ({@code REC-000001}, with the prefix from its settings) in {@code payment_sequences} (db/receivables.sql). Same atomic
 * mechanism as {@link InvoiceNumberSequence}: if the transaction is rolled back, the number is not consumed. The unique index
 * {@code uk_invoice_payments_company_number} is the final guarantee. Changing the
 * prefix does not restart the sequence.
 */
@Repository
public class PaymentNumberSequence {

    private final EntityManager entityManager;

    public PaymentNumberSequence(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    /** It must run in the collection's transaction. */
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
