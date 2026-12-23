package com.sanigest.purchasing.repository;

import com.sanigest.purchasing.entity.SupplierPayment;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/** Todas las consultas reciben {@code companyId}: autorizar no sustituye el filtro por empresa. */
public interface SupplierPaymentRepository extends JpaRepository<SupplierPayment, UUID> {

    Optional<SupplierPayment> findByCompanyIdAndIdempotencyKey(long companyId, UUID idempotencyKey);

    List<SupplierPayment> findByCompanyIdAndPurchaseIdOrderByPaymentDateAscNumberAsc(long companyId, UUID purchaseId);
}
