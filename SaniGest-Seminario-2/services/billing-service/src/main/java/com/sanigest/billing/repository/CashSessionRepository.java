package com.sanigest.billing.repository;

import com.sanigest.billing.entity.CashSession;
import com.sanigest.billing.enums.CashSessionStatus;

import jakarta.persistence.LockModeType;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Todas las consultas reciben {@code companyId}: autorizar no sustituye el filtro por empresa. */
public interface CashSessionRepository extends JpaRepository<CashSession, UUID>, JpaSpecificationExecutor<CashSession> {

    Optional<CashSession> findByCompanyIdAndId(long companyId, UUID id);

    Optional<CashSession> findByCompanyIdAndCashierIdAndStatus(long companyId, UUID cashierId, CashSessionStatus status);

    Optional<CashSession> findByCompanyIdAndOpenIdempotencyKey(long companyId, UUID key);

    Optional<CashSession> findByCompanyIdAndCloseIdempotencyKey(long companyId, UUID key);

    /** {@code FOR UPDATE}: los cobros y el cierre del turno se serializan y el segundo ve la versión nueva (409). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM CashSession s WHERE s.companyId = :companyId AND s.id = :id")
    Optional<CashSession> findByCompanyIdAndIdForUpdate(@Param("companyId") long companyId, @Param("id") UUID id);

    /** {@code FOR UPDATE}: el turno abierto del cajero, para sumarle una venta o una devolución en efectivo. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
        SELECT s FROM CashSession s WHERE s.companyId = :companyId AND s.cashierId = :cashierId
          AND s.status = com.sanigest.billing.enums.CashSessionStatus.OPEN""")
    Optional<CashSession> findOpenForUpdate(@Param("companyId") long companyId, @Param("cashierId") UUID cashierId);
}
