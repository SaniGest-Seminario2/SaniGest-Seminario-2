package com.sanigest.purchasing.repository;

import jakarta.persistence.EntityManager;

import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Correlativo de notas de proveedor por empresa ({@code NPR-000001}) en {@code supplier_note_sequences}
 * (db/supplier-notes.sql). Mismo mecanismo atómico que {@link PurchaseNumberSequence}. El índice único
 * {@code uk_supplier_notes_company_number} es la garantía final.
 */
@Repository
public class SupplierNoteNumberSequence {

    static final String PREFIX = "NPR-";

    private final EntityManager entityManager;

    public SupplierNoteNumberSequence(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    /** Debe ejecutarse en la transacción de la nota. */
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
