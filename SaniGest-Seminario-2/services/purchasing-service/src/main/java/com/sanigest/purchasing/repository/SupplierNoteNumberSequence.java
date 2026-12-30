package com.sanigest.purchasing.repository;

import jakarta.persistence.EntityManager;

import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Sequence of supplier notes per company ({@code NPR-000001}) in {@code supplier_note_sequences}
 * (db/supplier-notes.sql). Same atomic mechanism as {@link PurchaseNumberSequence}. The unique index
 * {@code uk_supplier_notes_company_number} is the final guarantee.
 */
@Repository
public class SupplierNoteNumberSequence {

    static final String PREFIX = "NPR-";

    private final EntityManager entityManager;

    public SupplierNoteNumberSequence(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    /** It must run in the note's transaction. */
    @Transactional(propagation = Propagation.MANDATORY)
    public String next(long companyId) {
        Number value = (Number) entityManager.createNativeQuery("""
                INSERT INTO supplier_note_sequences (company_id, last_value) VALUES (:companyId, 1)
                ON CONFLICT (company_id) DO UPDATE SET last_value = supplier_note_sequences.last_value + 1
                RETURNING last_value""")
            .setParameter("companyId", companyId)
            .getSingleResult();
        return PREFIX + String.format("%06d", value.longValue());
    }
}
