package com.sanigest.billing.repository;

import com.sanigest.billing.entity.Invoice;

import jakarta.persistence.LockModeType;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Todas las consultas reciben {@code companyId}: autorizar no sustituye el filtro por empresa. Las búsquedas con
 * {@link JpaSpecificationExecutor} parten de {@link InvoiceSpecifications}, que siempre lo incluye.
 */
public interface InvoiceRepository extends JpaRepository<Invoice, UUID>, JpaSpecificationExecutor<Invoice>,
        InvoiceTotalsRepository {

    Optional<Invoice> findByCompanyIdAndId(long companyId, UUID id);

    Optional<Invoice> findByCompanyIdAndIdempotencyKey(long companyId, UUID idempotencyKey);

    /** {@code FOR UPDATE}: dos ediciones simultáneas se serializan y la segunda ve la versión nueva (409). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT i FROM Invoice i WHERE i.companyId = :companyId AND i.id = :id")
    Optional<Invoice> findByCompanyIdAndIdForUpdate(@Param("companyId") long companyId, @Param("id") UUID id);
}
