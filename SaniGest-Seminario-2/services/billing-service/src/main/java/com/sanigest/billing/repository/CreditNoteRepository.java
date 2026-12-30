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

/** Every query takes {@code companyId}: authorizing does not replace the company filter. */
public interface CreditNoteRepository extends JpaRepository<CreditNote, UUID> {

    Optional<CreditNote> findByCompanyIdAndIdempotencyKey(long companyId, UUID idempotencyKey);

    Optional<CreditNote> findByCompanyIdAndId(long companyId, UUID id);

    /** Those of an invoice, from first to last. */
    List<CreditNote> findByCompanyIdAndInvoiceIdOrderByNumberAsc(long companyId, UUID invoiceId);

    /** The ones that refunded cash from a cash register shift. */
    List<CreditNote> findByCompanyIdAndCashSessionIdOrderByNumberDesc(long companyId, UUID cashSessionId);

    /** Those of a series ({@code B} or {@code E}) in a date range, inclusive. */
    List<CreditNote> findByCompanyIdAndNcfStartingWithAndIssueDateBetween(long companyId, String series, LocalDate from, LocalDate to);

    int countByCompanyIdAndNcfStartingWithAndIssueDateBetween(long companyId, String series, LocalDate from, LocalDate to);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT n FROM CreditNote n WHERE n.companyId = :companyId AND n.id = :id")
    Optional<CreditNote> findForUpdate(long companyId, UUID id);
}
