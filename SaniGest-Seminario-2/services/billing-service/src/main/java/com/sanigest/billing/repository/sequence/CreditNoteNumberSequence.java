package com.sanigest.billing.repository.sequence;

import jakarta.persistence.EntityManager;

import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Credit note sequence per company ({@code NC-000001}); same mechanism as {@link InvoiceNumberSequence}. */
@Repository
public class CreditNoteNumberSequence {

    private final EntityManager entityManager;

    public CreditNoteNumberSequence(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    /** It must run in the creation's transaction. */
    @Transactional(propagation = Propagation.MANDATORY)
    public String next(long companyId) {
        Number value = (Number) entityManager.createNativeQuery("""
                INSERT INTO credit_note_sequences (company_id, last_value) VALUES (:companyId, 1)
                ON CONFLICT (company_id) DO UPDATE SET last_value = credit_note_sequences.last_value + 1
                RETURNING last_value""")
            .setParameter("companyId", companyId)
            .getSingleResult();
        return "NC-" + String.format("%06d", value.longValue());
    }
}
