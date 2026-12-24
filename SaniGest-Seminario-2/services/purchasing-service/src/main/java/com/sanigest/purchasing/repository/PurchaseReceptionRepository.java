package com.sanigest.purchasing.repository;

import com.sanigest.purchasing.entity.PurchaseReception;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/** Todas las consultas reciben {@code companyId}: autorizar no sustituye el filtro por empresa. */
public interface PurchaseReceptionRepository extends JpaRepository<PurchaseReception, UUID> {

    Optional<PurchaseReception> findByCompanyIdAndIdempotencyKey(long companyId, UUID idempotencyKey);

    List<PurchaseReception> findByCompanyIdAndPurchaseIdOrderByNumberAsc(long companyId, UUID purchaseId);
}
