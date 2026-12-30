package com.sanigest.purchasing.repository;

import com.sanigest.purchasing.entity.SupplierNote;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/** Every query takes {@code companyId}: authorizing does not replace the company filter. */
public interface SupplierNoteRepository extends JpaRepository<SupplierNote, UUID> {

    Optional<SupplierNote> findByCompanyIdAndIdempotencyKey(long companyId, UUID idempotencyKey);

    Optional<SupplierNote> findByCompanyIdAndSupplierIdAndNcf(long companyId, UUID supplierId, String ncf);

    List<SupplierNote> findByCompanyIdAndPurchaseIdOrderByNumberAsc(long companyId, UUID purchaseId);

    List<SupplierNote> findByCompanyIdAndPurchaseIdInOrderByNumberAsc(long companyId, Collection<UUID> purchaseIds);

    List<SupplierNote> findByCompanyIdAndNoteDateBetween(long companyId, LocalDate from, LocalDate to);
}
