package com.sanigest.billing.repository;

import com.sanigest.billing.dtos.summary.CustomerBalance;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.enums.status.InvoiceStatus;
import com.sanigest.billing.repository.custom.InvoiceTotalsRepository;
import com.sanigest.billing.utils.specification.InvoiceSpecifications;
import com.sanigest.billing.utils.specification.ReceivableSpecifications;

import jakarta.persistence.LockModeType;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Every query takes {@code companyId}: authorizing does not replace the company filter. Searches with
 * {@link JpaSpecificationExecutor} start from {@link InvoiceSpecifications}, which always includes it.
 */
public interface InvoiceRepository extends JpaRepository<Invoice, UUID>, JpaSpecificationExecutor<Invoice>,
        InvoiceTotalsRepository {

    Optional<Invoice> findByCompanyIdAndId(long companyId, UUID id);

    Optional<Invoice> findByCompanyIdAndIdempotencyKey(long companyId, UUID idempotencyKey);

    /**
     * Balance per customer of their receivables (issued on credit and opening balances), with the same scope as
     * {@link ReceivableSpecifications}. A customer without a balance does not appear.
     */
    @Query("""
        SELECT new com.sanigest.billing.dtos.summary.CustomerBalance(i.customerId, SUM(i.balance)) FROM Invoice i
        WHERE i.companyId = :companyId AND i.customerId IN :customerIds
          AND i.status IN (com.sanigest.billing.enums.status.InvoiceStatus.ISSUED,
            com.sanigest.billing.enums.status.InvoiceStatus.OPENING_BALANCE)
          AND i.paymentCondition = com.sanigest.billing.enums.type.PaymentCondition.CREDIT
          AND i.balance > 0
        GROUP BY i.customerId""")
    List<CustomerBalance> outstandingByCustomer(@Param("companyId") long companyId,
        @Param("customerIds") Collection<UUID> customerIds);

    /** Receivables with a balance due on any of those dates. */
    @Query("""
        SELECT i FROM Invoice i
        WHERE i.companyId = :companyId AND i.dueDate IN :dueDates
          AND i.status IN (com.sanigest.billing.enums.status.InvoiceStatus.ISSUED,
            com.sanigest.billing.enums.status.InvoiceStatus.OPENING_BALANCE)
          AND i.paymentCondition = com.sanigest.billing.enums.type.PaymentCondition.CREDIT
          AND i.balance > 0
        ORDER BY i.dueDate, i.number, i.id""")
    List<Invoice> findOutstandingDueOn(@Param("companyId") long companyId, @Param("dueDates") Collection<LocalDate> dueDates);

    /** The issued ones of a series ({@code B} or {@code E}) in a date range, inclusive. */
    List<Invoice> findByCompanyIdAndStatusAndNcfStartingWithAndIssueDateBetween(long companyId, InvoiceStatus status, String series,
        LocalDate from, LocalDate to);

    int countByCompanyIdAndStatusAndNcfStartingWithAndIssueDateBetween(long companyId, InvoiceStatus status, String series,
        LocalDate from, LocalDate to);

    int countByCompanyIdAndStatusAndIssueDateBetween(long companyId, InvoiceStatus status, LocalDate from, LocalDate to);

    /** The cash sales whose cash went into a cash register shift. */
    List<Invoice> findByCompanyIdAndCashSessionIdOrderByNumberDesc(long companyId, UUID cashSessionId);

    List<Invoice> findByCompanyIdAndIdIn(long companyId, Collection<UUID> ids);

    /** @param numbers in lowercase */
    @Query("SELECT i FROM Invoice i WHERE i.companyId = :companyId AND i.status = :status AND LOWER(i.number) IN :numbers")
    List<Invoice> findByStatusAndNumbers(@Param("companyId") long companyId, @Param("status") InvoiceStatus status,
        @Param("numbers") Collection<String> numbers);

    /** Until the end of the transaction: two imports with the same key run one after the other. */
    @Query(value = "SELECT CAST(pg_advisory_xact_lock(hashtextextended(:key, 0)) AS text)", nativeQuery = true)
    String lock(@Param("key") String key);

    /** {@code FOR UPDATE}: two simultaneous edits are serialized and the second one sees the new version (409). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT i FROM Invoice i WHERE i.companyId = :companyId AND i.id = :id")
    Optional<Invoice> findByCompanyIdAndIdForUpdate(@Param("companyId") long companyId, @Param("id") UUID id);
}
