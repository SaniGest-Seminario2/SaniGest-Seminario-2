package com.sanigest.billing.repository;

import com.sanigest.billing.entity.Payment;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Todas las consultas reciben {@code companyId}: autorizar no sustituye el filtro por empresa. */
public interface PaymentRepository extends JpaRepository<Payment, UUID> {

    Optional<Payment> findByCompanyIdAndIdempotencyKey(long companyId, UUID idempotencyKey);

    /** Historial de una factura, del más antiguo al más reciente. */
    List<Payment> findByCompanyIdAndInvoiceIdOrderByPaymentDateAscNumberAsc(long companyId, UUID invoiceId);

    /** Los de un rango de fechas, inclusivo, en que el cliente retuvo algo. */
    @Query("""
        SELECT p FROM Payment p
        WHERE p.companyId = :companyId AND p.paymentDate BETWEEN :from AND :to
          AND (p.isrWithheld IS NOT NULL OR p.itbisWithheld IS NOT NULL)""")
    List<Payment> findWithheld(@Param("companyId") long companyId, @Param("from") LocalDate from, @Param("to") LocalDate to);
}
