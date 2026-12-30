package com.sanigest.billing.repository;

import com.sanigest.billing.entity.Payment;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Every query takes {@code companyId}: authorizing does not replace the company filter. */
public interface PaymentRepository extends JpaRepository<Payment, UUID> {

    Optional<Payment> findByCompanyIdAndIdempotencyKey(long companyId, UUID idempotencyKey);

    /** An invoice's history, from oldest to most recent. */
    List<Payment> findByCompanyIdAndInvoiceIdOrderByPaymentDateAscNumberAsc(long companyId, UUID invoiceId);

    /** Those in a date range, inclusive, in which the customer withheld something. */
    @Query("""
        SELECT p FROM Payment p
        WHERE p.companyId = :companyId AND p.paymentDate BETWEEN :from AND :to
          AND (p.isrWithheld IS NOT NULL OR p.itbisWithheld IS NOT NULL)""")
    List<Payment> findWithheld(@Param("companyId") long companyId, @Param("from") LocalDate from, @Param("to") LocalDate to);
}
