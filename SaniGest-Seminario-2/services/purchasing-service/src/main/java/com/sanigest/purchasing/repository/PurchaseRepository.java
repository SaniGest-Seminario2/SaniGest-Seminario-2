package com.sanigest.purchasing.repository;

import com.sanigest.purchasing.dtos.SupplierBalance;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.enums.PurchaseType;

import jakarta.persistence.LockModeType;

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

    /**
     * Saldo por proveedor de sus cuentas por pagar (registradas a crédito) de los tipos visibles, con el mismo alcance
     * que {@link PayableSpecifications}. Un proveedor sin saldo no aparece.
     */
    @Query("""
        SELECT new com.sanigest.purchasing.dtos.SupplierBalance(p.supplierId, SUM(p.balance)) FROM Purchase p
        WHERE p.companyId = :companyId AND p.supplierId IN :supplierIds AND p.type IN :types
          AND p.status = com.sanigest.purchasing.enums.PurchaseStatus.REGISTERED
          AND p.paymentCondition = com.sanigest.purchasing.enums.PaymentCondition.CREDIT
          AND p.balance > 0
        GROUP BY p.supplierId""")
    List<SupplierBalance> outstandingBySupplier(@Param("companyId") long companyId,
        @Param("supplierIds") Collection<UUID> supplierIds, @Param("types") Collection<PurchaseType> types);

    /** {@code FOR UPDATE}: dos ediciones simultáneas se serializan y la segunda ve la versión nueva (409). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Purchase p WHERE p.companyId = :companyId AND p.id = :id")
    Optional<Purchase> findByCompanyIdAndIdForUpdate(@Param("companyId") long companyId, @Param("id") UUID id);
}
