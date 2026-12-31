package com.sanigest.catalog.inventory.repository;

import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The warehouse of whatever does not say which one. Every company has exactly one. */
@Repository
public class DefaultWarehouse {

    private static final String CODE = "ALM-01";

    private final JdbcClient jdbc;

    public DefaultWarehouse(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** It creates it if the company does not have one yet. Two simultaneous calls get the same one. */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID of(long companyId) {
        return find(companyId).orElseGet(() -> {
            jdbc.sql("""
                    INSERT INTO warehouses (id, company_id, code, is_default) VALUES (:id, :companyId, :code, TRUE)
                    ON CONFLICT DO NOTHING
                    """)
                .param("id", UUID.randomUUID()).param("companyId", companyId).param("code", CODE).update();
            return find(companyId).orElseThrow();
        });
    }

    private Optional<UUID> find(long companyId) {
        return jdbc.sql("SELECT id FROM warehouses WHERE company_id = :companyId AND is_default")
            .param("companyId", companyId).query(UUID.class).optional();
    }
}
