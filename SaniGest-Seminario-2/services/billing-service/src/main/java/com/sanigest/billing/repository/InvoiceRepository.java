package com.sanigest.billing.repository;

import com.sanigest.billing.dtos.CustomerBalance;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.enums.InvoiceStatus;

import jakarta.persistence.LockModeType;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Todas las consultas reciben {@code companyId}: autorizar no sustituye el filtro por empresa. Las búsquedas con
 * {@link JpaSpecificationExecutor} parten de {@link InvoiceSpecifications}, que siempre lo incluye.
 */
public interface InvoiceRepository extends JpaRepository<Invoice, UUID>, JpaSpecificationExecutor<Invoice>,
        InvoiceTotalsRepository {

    Optional<Invoice> findByCompanyIdAndId(long companyId, UUID id);

    Optional<Invoice> findByCompanyIdAndIdempotencyKey(long companyId, UUID idempotencyKey);

    /**
     * Saldo por cliente de sus cuentas por cobrar (emitidas a crédito y saldos iniciales), con el mismo alcance que
     * {@link ReceivableSpecifications}. Un cliente sin saldo no aparece.
     */
    @Query("""
        SELECT new com.sanigest.billing.dtos.CustomerBalance(i.customerId, SUM(i.balance)) FROM Invoice i
        WHERE i.companyId = :companyId AND i.customerId IN :customerIds
          AND i.status IN (com.sanigest.billing.enums.InvoiceStatus.ISSUED,
            com.sanigest.billing.enums.InvoiceStatus.OPENING_BALANCE)
          AND i.paymentCondition = com.sanigest.billing.enums.PaymentCondition.CREDIT
          AND i.balance > 0
        GROUP BY i.customerId""")
    List<CustomerBalance> outstandingByCustomer(@Param("companyId") long companyId,
        @Param("customerIds") Collection<UUID> customerIds);

    /** Cuentas por cobrar con saldo que vencen en alguna de esas fechas. */
    @Query("""
        SELECT i FROM Invoice i
        WHERE i.companyId = :companyId AND i.dueDate IN :dueDates
          AND i.status IN (com.sanigest.billing.enums.InvoiceStatus.ISSUED,
            com.sanigest.billing.enums.InvoiceStatus.OPENING_BALANCE)
          AND i.paymentCondition = com.sanigest.billing.enums.PaymentCondition.CREDIT
          AND i.balance > 0
        ORDER BY i.dueDate, i.number, i.id""")
    List<Invoice> findOutstandingDueOn(@Param("companyId") long companyId, @Param("dueDates") Collection<LocalDate> dueDates);

    /** Las emitidas de una serie ({@code B} o {@code E}) en un rango de fechas, inclusivo. */
    List<Invoice> findByCompanyIdAndStatusAndNcfStartingWithAndIssueDateBetween(long companyId, InvoiceStatus status, String series,
        LocalDate from, LocalDate to);

    int countByCompanyIdAndStatusAndNcfStartingWithAndIssueDateBetween(long companyId, InvoiceStatus status, String series,
        LocalDate from, LocalDate to);

    int countByCompanyIdAndStatusAndIssueDateBetween(long companyId, InvoiceStatus status, LocalDate from, LocalDate to);

    /** Las ventas de contado cuyo efectivo entró en un turno de caja. */
    List<Invoice> findByCompanyIdAndCashSessionIdOrderByNumberDesc(long companyId, UUID cashSessionId);

    List<Invoice> findByCompanyIdAndIdIn(long companyId, Collection<UUID> ids);

    /** @param numbers en minúsculas */
    @Query("SELECT i FROM Invoice i WHERE i.companyId = :companyId AND i.status = :status AND LOWER(i.number) IN :numbers")
    List<Invoice> findByStatusAndNumbers(@Param("companyId") long companyId, @Param("status") InvoiceStatus status,
        @Param("numbers") Collection<String> numbers);

    /** Hasta el final de la transacción: dos importaciones con la misma clave se ejecutan una detrás de otra. */
    @Query(value = "SELECT CAST(pg_advisory_xact_lock(hashtextextended(:key, 0)) AS text)", nativeQuery = true)
    String lock(@Param("key") String key);

    /** {@code FOR UPDATE}: dos ediciones simultáneas se serializan y la segunda ve la versión nueva (409). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT i FROM Invoice i WHERE i.companyId = :companyId AND i.id = :id")
    Optional<Invoice> findByCompanyIdAndIdForUpdate(@Param("companyId") long companyId, @Param("id") UUID id);
}
