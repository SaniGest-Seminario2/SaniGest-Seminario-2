package com.sanigest.billing.repository;

import com.sanigest.billing.entity.Movement;
import com.sanigest.billing.utils.text.MovementTexts;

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

/** Read-only. Every query takes {@code companyId}: authorizing does not replace the company filter. */
public interface MovementRepository extends Repository<Movement, UUID>, JpaSpecificationExecutor<Movement> {

    Optional<Movement> findByCompanyIdAndId(long companyId, UUID id);

    List<Movement> findByCompanyIdAndIdIn(long companyId, Collection<UUID> ids);

    /** Current ones of an account that are not in any line of its bank statement. */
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

    /**
     * @param pattern what the number, the concept or the reference contains, for {@code LIKE}, already escaped
     * @param search  what else the text finds
     * @param number  its {@code number}, like {@code pattern}
     */
    @Query("""
        SELECT m FROM Movement m
        WHERE m.companyId = :companyId AND (m.accountId = :accountId OR m.destinationAccountId = :accountId)
          AND m.date BETWEEN :from AND :to AND m.voidedAt IS NULL
          AND NOT EXISTS (SELECT 1 FROM ReconciledMovement r WHERE r.accountId = :accountId AND r.movementId = m.id)
          AND (m.searchText LIKE :pattern ESCAPE '\\' OR m.category IN :#{#search.categories}
               OR m.conceptCode IN :#{#search.concepts}
               OR (m.conceptCode IN :#{#search.numbered} AND LOWER(m.sourceNumber) LIKE :number ESCAPE '\\'))
        ORDER BY m.date DESC, m.createdAt DESC, m.id""")
    Page<Movement> searchUnreconciled(long companyId, UUID accountId, LocalDate from, LocalDate to, String pattern,
        MovementTexts.Search search, String number, Pageable page);

    /** The account's money in minus money out; {@code null} without movements. */
    @Query("""
        SELECT SUM(CASE WHEN m.type = INCOME OR m.destinationAccountId = :accountId THEN m.amount ELSE -m.amount END)
        FROM Movement m
        WHERE m.companyId = :companyId AND (m.accountId = :accountId OR m.destinationAccountId = :accountId)
          AND m.date BETWEEN :from AND :to AND m.voidedAt IS NULL""")
    BigDecimal netOf(long companyId, UUID accountId, LocalDate from, LocalDate to);
}
