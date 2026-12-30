package com.sanigest.purchasing.repository;

import com.sanigest.purchasing.entity.SupplierPayment;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Every query takes {@code companyId}: authorizing does not replace the company filter. */
public interface SupplierPaymentRepository extends JpaRepository<SupplierPayment, UUID> {

    Optional<SupplierPayment> findByCompanyIdAndIdempotencyKey(long companyId, UUID idempotencyKey);

    List<SupplierPayment> findByCompanyIdAndPurchaseIdOrderByPaymentDateAscNumberAsc(long companyId, UUID purchaseId);

    List<SupplierPayment> findByCompanyIdAndPaymentDateBetween(long companyId, LocalDate from, LocalDate to);

    /** Payments of any company without an event in the outbox, from oldest to most recent. Only for the initial load. */
    @Query(nativeQuery = true, value = """
        SELECT p.* FROM purchase_payments p
        WHERE NOT EXISTS (SELECT 1 FROM outbox_events e
                          WHERE e.aggregate_type = :aggregateType AND e.aggregate_id = CAST(p.id AS text))
        ORDER BY p.created_at, p.id
        LIMIT :limit""")
    List<SupplierPayment> findWithoutEvent(@Param("aggregateType") String aggregateType, @Param("limit") int limit);
}
