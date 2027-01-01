package com.sanigest.billing.repository;

import com.sanigest.billing.entity.CashSession;
import com.sanigest.billing.enums.status.CashSessionStatus;

import jakarta.persistence.LockModeType;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Every query takes {@code companyId}: authorizing does not replace the company filter. */
public interface CashSessionRepository extends JpaRepository<CashSession, UUID>, JpaSpecificationExecutor<CashSession> {

    Optional<CashSession> findByCompanyIdAndId(long companyId, UUID id);

    Optional<CashSession> findByCompanyIdAndCashierIdAndStatus(long companyId, UUID cashierId, CashSessionStatus status);

    Optional<CashSession> findByCompanyIdAndOpenIdempotencyKey(long companyId, UUID key);

    Optional<CashSession> findByCompanyIdAndCloseIdempotencyKey(long companyId, UUID key);

    /** {@code FOR UPDATE}: the shift's collections and closing are serialized and the second one sees the new version (409). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM CashSession s WHERE s.companyId = :companyId AND s.id = :id")
    Optional<CashSession> findByCompanyIdAndIdForUpdate(@Param("companyId") long companyId, @Param("id") UUID id);

    /** {@code FOR UPDATE}: the cashier's open shift, to add a cash sale or refund to it. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
        SELECT s FROM CashSession s WHERE s.companyId = :companyId AND s.cashierId = :cashierId
          AND s.status = com.sanigest.billing.enums.status.CashSessionStatus.OPEN""")
    Optional<CashSession> findOpenForUpdate(@Param("companyId") long companyId, @Param("cashierId") UUID cashierId);
}
