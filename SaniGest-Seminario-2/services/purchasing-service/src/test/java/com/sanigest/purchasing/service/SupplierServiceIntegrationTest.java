package com.sanigest.purchasing.service;

import static com.sanigest.purchasing.support.SupplierCommands.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.purchasing.config.PostgreSqlTestConfig;
import com.sanigest.purchasing.enums.SupplierPaymentTerm;
import com.sanigest.purchasing.repository.SupplierRepository;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

/** Persistencia real en PostgreSQL con el esquema de Hibernate más db/suppliers.sql. */
@SpringBootTest(properties = {
    "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1/realms/sanigest",
    "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://127.0.0.1:1/realms/sanigest/protocol/openid-connect/certs"
})
@Import(PostgreSqlTestConfig.class)
class SupplierServiceIntegrationTest {

    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");
    private static final String INSERT = "INSERT INTO suppliers (id, company_id, name, tax_id, supply_type, payment_term, "
        + "credit_term_days, status, created_by, created_at, updated_at, version) "
        + "VALUES (?, 10, 'X', ?, 'BOTH', ?, ?, 'ACTIVE', ?, now(), now(), 0)";

    @Autowired private SupplierService service;
    @Autowired private SupplierRepository repository;
    @Autowired private JdbcTemplate jdbc;

    @BeforeEach
    void clean() {
        repository.deleteAll();
    }

    @Test
    void persistsSupplierWithAuditFields() {
        var supplier = service.create(command(10, RNC, SupplierPaymentTerm.CREDIT, 30), ACTOR);

        var stored = repository.findById(supplier.getId()).orElseThrow();
        assertEquals(10, stored.getCompanyId());
        assertEquals(RNC, stored.getTaxId());
        assertEquals(30, stored.getCreditTermDays());
        assertEquals(ACTOR, stored.getCreatedBy());
        assertNotNull(stored.getCreatedAt());
        assertEquals(stored.getCreatedAt(), stored.getUpdatedAt());
    }

    @Test
    void sameTaxIdInTheSameCompanyIsAlreadyExists() {
        service.create(cash(10, RNC), ACTOR);
        var e = assertThrows(ServiceException.class, () -> service.create(cash(10, RNC), ACTOR));
        assertEquals(ErrorCode.ALREADY_EXISTS, e.getCode());
        assertEquals("Ya existe un proveedor con ese documento en la empresa", e.getMessage());
        assertEquals(1, repository.count());
    }

    @Test
    void sameTaxIdInAnotherCompanyAndSuppliersWithoutTaxIdAreAllowed() {
        service.create(cash(10, RNC), ACTOR);
        service.create(cash(20, RNC), ACTOR);
        service.create(cash(10, null), ACTOR);
        service.create(cash(10, null), ACTOR);
        assertEquals(4, repository.count());
    }

    @Test
    void databaseEnforcesUniquenessTaxIdShapeAndCreditTerm() {
        service.create(cash(10, CEDULA), ACTOR);
        assertThrows(Exception.class, () -> jdbc.update(INSERT, UUID.randomUUID(), CEDULA, "CASH", null, ACTOR));
        assertThrows(Exception.class, () -> jdbc.update(INSERT, UUID.randomUUID(), "001-1391820", "CASH", null, ACTOR));
        assertThrows(Exception.class, () -> jdbc.update(INSERT, UUID.randomUUID(), null, "CASH", 30, ACTOR));
        assertThrows(Exception.class, () -> jdbc.update(INSERT, UUID.randomUUID(), null, "CREDIT", null, ACTOR));
        assertThrows(Exception.class, () -> jdbc.update(INSERT, UUID.randomUUID(), null, "BOTH", 45, ACTOR));
        assertEquals(1, jdbc.update(INSERT, UUID.randomUUID(), null, "BOTH", 90, ACTOR));
    }
}
