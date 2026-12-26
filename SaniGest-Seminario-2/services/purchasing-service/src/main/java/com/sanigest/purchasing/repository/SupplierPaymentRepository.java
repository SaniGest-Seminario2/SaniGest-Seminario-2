package com.sanigest.purchasing.repository;

import com.sanigest.purchasing.entity.SupplierPayment;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Todas las consultas reciben {@code companyId}: autorizar no sustituye el filtro por empresa. */
public interface SupplierPaymentRepository extends JpaRepository<SupplierPayment, UUID> {

    Optional<SupplierPayment> findByCompanyIdAndIdempotencyKey(long companyId, UUID idempotencyKey);

    List<SupplierPayment> findByCompanyIdAndPurchaseIdOrderByPaymentDateAscNumberAsc(long companyId, UUID purchaseId);

    List<SupplierPayment> findByCompanyIdAndPaymentDateBetween(long companyId, LocalDate from, LocalDate to);

    /** Pagos de cualquier empresa sin evento en el outbox, del más antiguo al más reciente. Solo para la carga inicial. */
    @Query(nativeQuery = true, value = """
        SELECT p.* FROM purchase_payments p
        WHERE NOT EXISTS (SELECT 1 FROM outbox_events e
                          WHERE e.aggregate_type = :aggregateType AND e.aggregate_id = CAST(p.id AS text))
        ORDER BY p.created_at, p.id
        LIMIT :limit""")
    List<SupplierPayment> findWithoutEvent(@Param("aggregateType") String aggregateType, @Param("limit") int limit);
}
