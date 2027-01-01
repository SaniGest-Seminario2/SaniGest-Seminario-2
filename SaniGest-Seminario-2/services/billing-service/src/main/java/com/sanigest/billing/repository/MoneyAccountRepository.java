package com.sanigest.billing.repository;

import com.sanigest.billing.entity.MoneyAccount;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

/** Every query takes {@code companyId}: authorizing does not replace the company filter. */
public interface MoneyAccountRepository extends JpaRepository<MoneyAccount, UUID> {

    List<MoneyAccount> findByCompanyId(long companyId);

    Optional<MoneyAccount> findByCompanyIdAndId(long companyId, UUID id);

    boolean existsByCompanyId(long companyId);

    /**
     * Movements of each account from its starting date to {@code to}, signed: {@code before}, those earlier than
     * {@code from}; {@code total}, all of them. {@code null} if there are none. A transfer subtracts at the source and
     * adds at the destination. Voided ones do not count.
     */
    @Query("""
        SELECT a.id AS accountId,
               SUM(CASE WHEN m.type = INCOME OR m.destinationAccountId = a.id THEN m.amount ELSE -m.amount END)
                   FILTER (WHERE m.date < :from) AS before,
               SUM(CASE WHEN m.type = INCOME OR m.destinationAccountId = a.id THEN m.amount ELSE -m.amount END) AS total
        FROM MoneyAccount a JOIN Movement m ON m.companyId = a.companyId
             AND (m.accountId = a.id OR m.destinationAccountId = a.id) AND m.date >= a.startingDate AND m.date <= :to
             AND m.voidedAt IS NULL
        WHERE a.companyId = :companyId
        GROUP BY a.id""")
    List<AccountFlow> findFlows(long companyId, LocalDate from, LocalDate to);

    interface AccountFlow {
        UUID getAccountId();
        BigDecimal getBefore();
        BigDecimal getTotal();
    }

    /** Initial accounts of a company. Two simultaneous first queries do not duplicate them. */
    @Modifying
    @Query(nativeQuery = true, value = """
        INSERT INTO money_accounts (id, company_id, code, name, type, active, created_at)
        SELECT gen_random_uuid(), :companyId, d.code, d.name, d.type, TRUE, now()
        FROM (VALUES ('GENERAL_CASH', 'Caja general', 'CASH'), ('PETTY_CASH', 'Caja chica', 'CASH'),
                     ('CARDS_RECEIVABLE', 'Tarjetas por liquidar', 'CARD')) AS d (code, name, type)
        ON CONFLICT DO NOTHING""")
    void insertDefaults(long companyId);
}
