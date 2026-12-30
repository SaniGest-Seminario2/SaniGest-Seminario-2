package com.sanigest.purchasing.repository;

import com.sanigest.purchasing.entity.PurchaseReception;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/** Every query takes {@code companyId}: authorizing does not replace the company filter. */
public interface PurchaseReceptionRepository extends JpaRepository<PurchaseReception, UUID> {

    Optional<PurchaseReception> findByCompanyIdAndIdempotencyKey(long companyId, UUID idempotencyKey);

    List<PurchaseReception> findByCompanyIdAndPurchaseIdOrderByNumberAsc(long companyId, UUID purchaseId);
}
