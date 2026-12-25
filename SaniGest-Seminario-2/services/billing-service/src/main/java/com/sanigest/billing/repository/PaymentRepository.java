package com.sanigest.billing.repository;

import com.sanigest.billing.entity.Payment;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/** Todas las consultas reciben {@code companyId}: autorizar no sustituye el filtro por empresa. */
public interface PaymentRepository extends JpaRepository<Payment, UUID> {

    Optional<Payment> findByCompanyIdAndIdempotencyKey(long companyId, UUID idempotencyKey);

    /** Historial de una factura, del más antiguo al más reciente. */
    List<Payment> findByCompanyIdAndInvoiceIdOrderByPaymentDateAscNumberAsc(long companyId, UUID invoiceId);
}
