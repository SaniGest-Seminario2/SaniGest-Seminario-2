package com.sanigest.purchasing.repository;

import com.sanigest.purchasing.dtos.summary.SupplierBalance;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.enums.status.PurchaseStatus;
import com.sanigest.purchasing.enums.type.PurchaseType;
import com.sanigest.purchasing.repository.custom.PurchaseTotalsRepository;
import com.sanigest.purchasing.utils.specification.PayableSpecifications;
import com.sanigest.purchasing.utils.specification.PurchaseSpecifications;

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
 * All queries receive {@code companyId}: authorizing does not replace the filter by company. The searches with
 * {@link JpaSpecificationExecutor} start from {@link PurchaseSpecifications}, which always includes it.
 */
public interface PurchaseRepository extends JpaRepository<Purchase, UUID>, JpaSpecificationExecutor<Purchase>,
        PurchaseTotalsRepository {

    Optional<Purchase> findByCompanyIdAndId(long companyId, UUID id);

    Optional<Purchase> findByCompanyIdAndIdempotencyKey(long companyId, UUID idempotencyKey);

    Optional<Purchase> findFirstByCompanyIdAndSupplierIdAndNcfAndStatus(long companyId, UUID supplierId, String ncf,
        PurchaseStatus status);

    List<Purchase> findByCompanyIdAndIdIn(long companyId, Collection<UUID> ids);

    List<Purchase> findByCompanyIdAndStatusAndDocumentDateBetween(long companyId, PurchaseStatus status, LocalDate from,
        LocalDate to);

    int countByCompanyIdAndStatusAndDocumentDateBetween(long companyId, PurchaseStatus status, LocalDate from, LocalDate to);

    /**
     * Balance per supplier of their payables (registered on credit and opening balances) of the visible types, with the same scope as
     * {@link PayableSpecifications}. A supplier without a balance does not appear.
     */
    @Query("""
        SELECT new com.sanigest.purchasing.dtos.summary.SupplierBalance(p.supplierId, SUM(p.balance)) FROM Purchase p
        WHERE p.companyId = :companyId AND p.supplierId IN :supplierIds AND p.type IN :types
          AND p.status IN (com.sanigest.purchasing.enums.status.PurchaseStatus.REGISTERED,
            com.sanigest.purchasing.enums.status.PurchaseStatus.OPENING_BALANCE)
          AND p.paymentCondition = com.sanigest.purchasing.enums.type.PaymentCondition.CREDIT
          AND p.balance > 0
        GROUP BY p.supplierId""")
    List<SupplierBalance> outstandingBySupplier(@Param("companyId") long companyId,
        @Param("supplierIds") Collection<UUID> supplierIds, @Param("types") Collection<PurchaseType> types);

    /** @param numbers in lowercase */
    @Query("SELECT p FROM Purchase p WHERE p.companyId = :companyId AND p.status = :status AND LOWER(p.number) IN :numbers")
    List<Purchase> findByStatusAndNumbers(@Param("companyId") long companyId, @Param("status") PurchaseStatus status,
        @Param("numbers") Collection<String> numbers);

    /** Until the end of the transaction: two imports with the same key run one after the other. */
    @Query(value = "SELECT CAST(pg_advisory_xact_lock(hashtextextended(:key, 0)) AS text)", nativeQuery = true)
    String lock(@Param("key") String key);

    /** {@code FOR UPDATE}: two simultaneous edits are serialized and the second one sees the new version (409). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Purchase p WHERE p.companyId = :companyId AND p.id = :id")
    Optional<Purchase> findByCompanyIdAndIdForUpdate(@Param("companyId") long companyId, @Param("id") UUID id);

    /**
     * Cash documents with an amount ({@link Purchase#isPaidInCash()}) of any company without a money-out event in the
     * outbox, from oldest to most recent. Only for the initial load.
     */
    @Query(nativeQuery = true, value = """
        SELECT p.* FROM purchases p
        WHERE p.status = 'REGISTERED' AND p.payment_condition = 'CASH' AND p.total > 0
          AND NOT EXISTS (SELECT 1 FROM outbox_events e
                          WHERE e.aggregate_type = :aggregateType AND e.aggregate_id = CAST(p.id AS text))
        ORDER BY p.created_at, p.id
        LIMIT :limit""")
    List<Purchase> findCashWithoutEvent(@Param("aggregateType") String aggregateType, @Param("limit") int limit);
}
