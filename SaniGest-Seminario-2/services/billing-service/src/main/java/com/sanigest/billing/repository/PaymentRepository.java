package com.sanigest.billing.repository;

import com.sanigest.billing.dtos.view.CustomerPayment;
import com.sanigest.billing.entity.Payment;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Every query takes {@code companyId}: authorizing does not replace the company filter. */
public interface PaymentRepository extends JpaRepository<Payment, UUID> {

    Optional<Payment> findByCompanyIdAndIdempotencyKey(long companyId, UUID idempotencyKey);

    /** An invoice's history, from oldest to most recent. */
    List<Payment> findByCompanyIdAndInvoiceIdOrderByPaymentDateAscNumberAsc(long companyId, UUID invoiceId);

    /** A customer's, from most recent to oldest. */
    @Query("""
        SELECT new com.sanigest.billing.dtos.view.CustomerPayment(p, i.number)
        FROM Payment p JOIN Invoice i ON i.companyId = p.companyId AND i.id = p.invoiceId
        WHERE p.companyId = :companyId AND i.customerId = :customerId
        ORDER BY p.paymentDate DESC, p.createdAt DESC, p.id""")
    Page<CustomerPayment> findByCustomer(@Param("companyId") long companyId, @Param("customerId") UUID customerId, Pageable page);

    /** Those in a date range, inclusive, in which the customer withheld something. */
    @Query("""
        SELECT p FROM Payment p
        WHERE p.companyId = :companyId AND p.paymentDate BETWEEN :from AND :to
          AND (p.isrWithheld IS NOT NULL OR p.itbisWithheld IS NOT NULL)""")
    List<Payment> findWithheld(@Param("companyId") long companyId, @Param("from") LocalDate from, @Param("to") LocalDate to);
}
