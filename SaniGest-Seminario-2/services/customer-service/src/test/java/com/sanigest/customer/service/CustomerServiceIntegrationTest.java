package com.sanigest.customer.service;

import static com.sanigest.customer.support.CustomerCommands.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.customer.config.PostgreSqlTestConfig;
import com.sanigest.customer.dtos.UpdateCustomerCommand;
import com.sanigest.customer.repository.CustomerRepository;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

/** Persistencia real en PostgreSQL con el esquema de Hibernate más db/customers.sql. */
@SpringBootTest(properties = {
    "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1/realms/sanigest",
    "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://127.0.0.1:1/realms/sanigest/protocol/openid-connect/certs"
})
@Import(PostgreSqlTestConfig.class)
class CustomerServiceIntegrationTest {

    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");

    @Autowired private CustomerService service;
    @Autowired private CustomerRepository repository;
    @Autowired private JdbcTemplate jdbc;

    @BeforeEach
    void clean() {
        repository.deleteAll();
    }

    @Test
    void persistsCustomerWithAuditFields() {
        var customer = service.create(individual(10, CEDULA), ACTOR);

        var stored = repository.findById(customer.getId()).orElseThrow();
        assertEquals(10, stored.getCompanyId());
        assertEquals(CEDULA, stored.getTaxId());
        assertEquals(ACTOR, stored.getCreatedBy());
        assertNotNull(stored.getCreatedAt());
        assertEquals(stored.getCreatedAt(), stored.getUpdatedAt());
    }

    @Test
    void sameTaxIdInTheSameCompanyIsAlreadyExists() {
        service.create(individual(10, CEDULA), ACTOR);
        var e = assertThrows(ServiceException.class, () -> service.create(individual(10, CEDULA), ACTOR));
        assertEquals(ErrorCode.ALREADY_EXISTS, e.getCode());
        assertEquals(1, repository.count());
    }

    @Test
    void sameTaxIdInAnotherCompanyAndCustomersWithoutTaxIdAreAllowed() {
        service.create(individual(10, CEDULA), ACTOR);
        service.create(individual(20, CEDULA), ACTOR);
        service.create(individual(10, null), ACTOR);
        service.create(individual(10, null), ACTOR);
        assertEquals(4, repository.count());
    }

    @Test
    void updatesWithTheCurrentVersionAndKeepsTheAuthor() {
        var created = service.create(individual(10, null), ACTOR);

        var updated = service.update(new UpdateCustomerCommand(created.getId(), created.getVersion(), individual(10, CEDULA)));

        assertEquals(CEDULA, updated.getTaxId());
        assertEquals(ACTOR, updated.getCreatedBy());
        assertEquals(created.getVersion() + 1, updated.getVersion());
        var stale = new UpdateCustomerCommand(created.getId(), created.getVersion(), individual(10, null));
        assertEquals(ErrorCode.ALREADY_EXISTS, assertThrows(ServiceException.class, () -> service.update(stale)).getCode());
        // Guardar otra vez con su propio documento no es un duplicado.
        service.update(new UpdateCustomerCommand(created.getId(), updated.getVersion(), individual(10, CEDULA)));
    }

    @Test
    void cannotTakeAnotherCustomersTaxIdNorEditAnotherCompany() {
        service.create(individual(10, CEDULA), ACTOR);
        var other = service.create(individual(10, null), ACTOR);

        var duplicate = new UpdateCustomerCommand(other.getId(), other.getVersion(), individual(10, CEDULA));
        assertEquals(ErrorCode.ALREADY_EXISTS, assertThrows(ServiceException.class, () -> service.update(duplicate)).getCode());
        var foreign = new UpdateCustomerCommand(other.getId(), other.getVersion(), individual(20, null));
        assertEquals(ErrorCode.NOT_FOUND, assertThrows(ServiceException.class, () -> service.update(foreign)).getCode());
    }

    @Test
    void databaseEnforcesUniquenessAndTaxIdShape() {
        service.create(individual(10, CEDULA), ACTOR);
        String insert = "INSERT INTO customers (id, company_id, customer_type, full_name, tax_id, country, "
            + "fiscal_receipt_type, payment_term, category, status, created_by, created_at, updated_at, version) "
            + "VALUES (?, 10, 'INDIVIDUAL', 'X', ?, 'RD', 'FINAL_CONSUMER', 'CASH', 'REGULAR', 'ACTIVE', ?, now(), now(), 0)";
        assertThrows(Exception.class, () -> jdbc.update(insert, UUID.randomUUID(), CEDULA, ACTOR));
        assertThrows(Exception.class, () -> jdbc.update(insert, UUID.randomUUID(), "001-1391820", ACTOR));
    }
}
