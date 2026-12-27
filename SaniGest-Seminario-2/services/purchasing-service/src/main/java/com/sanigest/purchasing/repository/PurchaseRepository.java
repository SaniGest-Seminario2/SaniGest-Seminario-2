package com.sanigest.purchasing.repository;

import com.sanigest.purchasing.dtos.SupplierBalance;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.enums.PurchaseStatus;
import com.sanigest.purchasing.enums.PurchaseType;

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
 * Todas las consultas reciben {@code companyId}: autorizar no sustituye el filtro por empresa. Las búsquedas con
 * {@link JpaSpecificationExecutor} parten de {@link PurchaseSpecifications}, que siempre lo incluye.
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
     * Saldo por proveedor de sus cuentas por pagar (registradas a crédito y saldos iniciales) de los tipos visibles, con el mismo alcance
     * que {@link PayableSpecifications}. Un proveedor sin saldo no aparece.
     */
    @Query("""
        SELECT new com.sanigest.purchasing.dtos.SupplierBalance(p.supplierId, SUM(p.balance)) FROM Purchase p
        WHERE p.companyId = :companyId AND p.supplierId IN :supplierIds AND p.type IN :types
          AND p.status IN (com.sanigest.purchasing.enums.PurchaseStatus.REGISTERED,
            com.sanigest.purchasing.enums.PurchaseStatus.OPENING_BALANCE)
          AND p.paymentCondition = com.sanigest.purchasing.enums.PaymentCondition.CREDIT
          AND p.balance > 0
        GROUP BY p.supplierId""")
    List<SupplierBalance> outstandingBySupplier(@Param("companyId") long companyId,
        @Param("supplierIds") Collection<UUID> supplierIds, @Param("types") Collection<PurchaseType> types);

    /** @param numbers en minúsculas */
    @Query("SELECT p FROM Purchase p WHERE p.companyId = :companyId AND p.status = :status AND LOWER(p.number) IN :numbers")
    List<Purchase> findByStatusAndNumbers(@Param("companyId") long companyId, @Param("status") PurchaseStatus status,
        @Param("numbers") Collection<String> numbers);

    /** Hasta el final de la transacción: dos importaciones con la misma clave se ejecutan una detrás de otra. */
    @Query(value = "SELECT CAST(pg_advisory_xact_lock(hashtextextended(:key, 0)) AS text)", nativeQuery = true)
    String lock(@Param("key") String key);

    /** {@code FOR UPDATE}: dos ediciones simultáneas se serializan y la segunda ve la versión nueva (409). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Purchase p WHERE p.companyId = :companyId AND p.id = :id")
    Optional<Purchase> findByCompanyIdAndIdForUpdate(@Param("companyId") long companyId, @Param("id") UUID id);

    /**
     * Registros de contado con importe ({@link Purchase#isPaidInCash()}) de cualquier empresa sin evento de egreso en el
     * outbox, del más antiguo al más reciente. Solo para la carga inicial.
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
