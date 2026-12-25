package com.sanigest.billing.repository;

import com.sanigest.billing.entity.MoneyAccount;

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
