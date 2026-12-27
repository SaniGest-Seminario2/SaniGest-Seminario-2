package com.sanigest.billing.repository;

import com.sanigest.billing.entity.CreditNote;

import jakarta.persistence.LockModeType;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

/** Todas las consultas reciben {@code companyId}: autorizar no sustituye el filtro por empresa. */
public interface CreditNoteRepository extends JpaRepository<CreditNote, UUID> {

    Optional<CreditNote> findByCompanyIdAndIdempotencyKey(long companyId, UUID idempotencyKey);

    Optional<CreditNote> findByCompanyIdAndId(long companyId, UUID id);

    /** Las de una factura, de la primera a la última. */
    List<CreditNote> findByCompanyIdAndInvoiceIdOrderByNumberAsc(long companyId, UUID invoiceId);

    /** Las que devolvieron efectivo de un turno de caja. */
    List<CreditNote> findByCompanyIdAndCashSessionIdOrderByNumberDesc(long companyId, UUID cashSessionId);

    /** Las de una serie ({@code B} o {@code E}) en un rango de fechas, inclusivo. */
    List<CreditNote> findByCompanyIdAndNcfStartingWithAndIssueDateBetween(long companyId, String series, LocalDate from, LocalDate to);

    int countByCompanyIdAndNcfStartingWithAndIssueDateBetween(long companyId, String series, LocalDate from, LocalDate to);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT n FROM CreditNote n WHERE n.companyId = :companyId AND n.id = :id")
    Optional<CreditNote> findForUpdate(long companyId, UUID id);
}
