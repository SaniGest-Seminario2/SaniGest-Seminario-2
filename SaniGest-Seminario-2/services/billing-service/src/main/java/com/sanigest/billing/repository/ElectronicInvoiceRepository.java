package com.sanigest.billing.repository;

import com.sanigest.billing.entity.ElectronicInvoice;

import jakarta.persistence.LockModeType;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ElectronicInvoiceRepository extends JpaRepository<ElectronicInvoice, UUID> {

    /** De todas las empresas: solo para el envío en segundo plano. */
    @Query("SELECT e.invoiceId FROM ElectronicInvoice e WHERE e.nextAttemptAt <= :now ORDER BY e.nextAttemptAt")
    List<UUID> findDue(@Param("now") Instant now, Limit limit);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT e FROM ElectronicInvoice e WHERE e.invoiceId = :id")
    Optional<ElectronicInvoice> findForUpdate(@Param("id") UUID id);
}
