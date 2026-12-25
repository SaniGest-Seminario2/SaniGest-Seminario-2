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

/** Todas las consultas reciben {@code companyId}: autorizar no sustituye el filtro por empresa. */
public interface MoneyAccountRepository extends JpaRepository<MoneyAccount, UUID> {

    List<MoneyAccount> findByCompanyId(long companyId);

    Optional<MoneyAccount> findByCompanyIdAndId(long companyId, UUID id);

    boolean existsByCompanyId(long companyId);

    /**
     * Movimientos de cada cuenta desde su fecha de partida hasta {@code to}, con signo: {@code before}, los anteriores a
     * {@code from}; {@code total}, todos. {@code null} si no hay. Una transferencia resta en el origen y suma en el
     * destino. Lo anulado no cuenta.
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
    List<AccountFlow> flows(long companyId, LocalDate from, LocalDate to);

    interface AccountFlow {
        UUID getAccountId();
        BigDecimal getBefore();
        BigDecimal getTotal();
    }

    /** Cuentas iniciales de una empresa. Dos primeras consultas simultáneas no las duplican. */
    @Modifying
    @Query(nativeQuery = true, value = """
        INSERT INTO money_accounts (id, company_id, code, name, type, active, created_at)
        SELECT gen_random_uuid(), :companyId, d.code, d.name, d.type, TRUE, now()
        FROM (VALUES ('GENERAL_CASH', 'Caja general', 'CASH'), ('PETTY_CASH', 'Caja chica', 'CASH'),
                     ('CARDS_RECEIVABLE', 'Tarjetas por liquidar', 'CARD')) AS d (code, name, type)
        ON CONFLICT DO NOTHING""")
    void insertDefaults(long companyId);
}
