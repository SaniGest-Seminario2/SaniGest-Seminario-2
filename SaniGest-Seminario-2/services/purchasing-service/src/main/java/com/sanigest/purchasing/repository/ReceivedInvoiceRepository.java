package com.sanigest.purchasing.repository;

import com.sanigest.purchasing.dtos.view.ReceivedInvoiceView.PurchaseLink;
import com.sanigest.purchasing.entity.ReceivedInvoice;

import jakarta.persistence.LockModeType;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Everything a user requests filters by {@code companyId}; the sending of responses does not: it belongs to the system. */
public interface ReceivedInvoiceRepository
        extends JpaRepository<ReceivedInvoice, UUID>, JpaSpecificationExecutor<ReceivedInvoice> {

    Optional<ReceivedInvoice> findByCompanyIdAndId(long companyId, UUID id);

    Optional<ReceivedInvoice> findByCompanyIdAndIssuerTaxIdAndNcf(long companyId, String issuerTaxId, String ncf);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM ReceivedInvoice r WHERE r.id = :id")
    Optional<ReceivedInvoice> findForUpdate(@Param("id") UUID id);

    @Query("SELECT r.id FROM ReceivedInvoice r WHERE r.nextAttemptAt <= :now ORDER BY r.nextAttemptAt")
    List<UUID> findDue(@Param("now") Instant now, Limit limit);

    /** What is registered with those receipts, drafts included. From oldest to most recent. */
    @Query("""
        SELECT new com.sanigest.purchasing.dtos.view.ReceivedInvoiceView$PurchaseLink(p.supplierId, p.ncf, p.id, p.number)
        FROM Purchase p
        WHERE p.companyId = :companyId AND p.supplierId IN :suppliers AND p.ncf IN :ncfs
        ORDER BY p.number""")
    List<PurchaseLink> findPurchases(@Param("companyId") long companyId, @Param("suppliers") Collection<UUID> suppliers,
        @Param("ncfs") Collection<String> ncfs);
}
