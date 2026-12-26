package com.sanigest.billing.repository;

import com.sanigest.billing.entity.Movement;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** Solo lectura. Todas las consultas reciben {@code companyId}: autorizar no sustituye el filtro por empresa. */
public interface MovementRepository extends Repository<Movement, UUID>, JpaSpecificationExecutor<Movement> {

    Optional<Movement> findByCompanyIdAndId(long companyId, UUID id);

    List<Movement> findByCompanyIdAndIdIn(long companyId, Collection<UUID> ids);

    /** Vigentes de una cuenta que no están en ninguna línea de su estado de cuenta. */
    @Query("""
        SELECT m FROM Movement m
        WHERE m.companyId = :companyId AND (m.accountId = :accountId OR m.destinationAccountId = :accountId)
          AND m.date BETWEEN :from AND :to AND m.voidedAt IS NULL
          AND NOT EXISTS (SELECT 1 FROM ReconciledMovement r WHERE r.accountId = :accountId AND r.movementId = m.id)""")
    List<Movement> findUnreconciled(long companyId, UUID accountId, LocalDate from, LocalDate to);

    @Query("""
        SELECT COUNT(m) FROM Movement m
        WHERE m.companyId = :companyId AND (m.accountId = :accountId OR m.destinationAccountId = :accountId)
          AND m.date BETWEEN :from AND :to AND m.voidedAt IS NULL
          AND NOT EXISTS (SELECT 1 FROM ReconciledMovement r WHERE r.accountId = :accountId AND r.movementId = m.id)""")
    long countUnreconciled(long companyId, UUID accountId, LocalDate from, LocalDate to);

    /** @param pattern para {@code LIKE}, ya escapado */
    @Query("""
        SELECT m FROM Movement m
        WHERE m.companyId = :companyId AND (m.accountId = :accountId OR m.destinationAccountId = :accountId)
          AND m.date BETWEEN :from AND :to AND m.voidedAt IS NULL
          AND NOT EXISTS (SELECT 1 FROM ReconciledMovement r WHERE r.accountId = :accountId AND r.movementId = m.id)
          AND m.searchText LIKE :pattern ESCAPE '\\'
        ORDER BY m.date DESC, m.createdAt DESC, m.id""")
    Page<Movement> searchUnreconciled(long companyId, UUID accountId, LocalDate from, LocalDate to, String pattern,
        Pageable page);

    /** Entradas menos salidas de la cuenta; {@code null} sin movimientos. */
    @Query("""
        SELECT SUM(CASE WHEN m.type = INCOME OR m.destinationAccountId = :accountId THEN m.amount ELSE -m.amount END)
        FROM Movement m
        WHERE m.companyId = :companyId AND (m.accountId = :accountId OR m.destinationAccountId = :accountId)
          AND m.date BETWEEN :from AND :to AND m.voidedAt IS NULL""")
    BigDecimal netOf(long companyId, UUID accountId, LocalDate from, LocalDate to);
}
