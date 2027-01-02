package com.sanigest.customer.service;

import static com.sanigest.customer.support.CustomerCommands.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.customer.config.PostgreSqlTestConfig;
import com.sanigest.customer.dtos.command.UpdateCustomerCommand;
import com.sanigest.customer.dtos.result.ImportResult;
import com.sanigest.customer.repository.CustomerRepository;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

/** Real persistence in PostgreSQL with the schema of the Flyway migrations. */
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
        var exception = assertThrows(ServiceException.class, () -> service.create(individual(10, CEDULA), ACTOR));
        assertEquals(ErrorCode.ALREADY_EXISTS, exception.getCode());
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

        var updated = service.update(new UpdateCustomerCommand(created.getId(), created.getVersion(), individual(10, CEDULA)), ACTOR);

        assertEquals(CEDULA, updated.getTaxId());
        assertEquals(ACTOR, updated.getCreatedBy());
        assertEquals(created.getVersion() + 1, updated.getVersion());
        var stale = new UpdateCustomerCommand(created.getId(), created.getVersion(), individual(10, null));
        assertEquals(ErrorCode.ALREADY_EXISTS, assertThrows(ServiceException.class, () -> service.update(stale, ACTOR)).getCode());
        // Saving again with its own document is not a duplicate.
        service.update(new UpdateCustomerCommand(created.getId(), updated.getVersion(), individual(10, CEDULA)), ACTOR);
    }

    @Test
    void cannotTakeAnotherCustomersTaxIdNorEditAnotherCompany() {
        service.create(individual(10, CEDULA), ACTOR);
        var other = service.create(individual(10, null), ACTOR);

        var duplicate = new UpdateCustomerCommand(other.getId(), other.getVersion(), individual(10, CEDULA));
        assertEquals(ErrorCode.ALREADY_EXISTS, assertThrows(ServiceException.class, () -> service.update(duplicate, ACTOR)).getCode());
        var foreign = new UpdateCustomerCommand(other.getId(), other.getVersion(), individual(20, null));
        assertEquals(ErrorCode.NOT_FOUND, assertThrows(ServiceException.class, () -> service.update(foreign, ACTOR)).getCode());
    }

    @Test
    void importSkipsExistingCustomersSoRepeatingItNeverDuplicates() {
        service.create(individual(10, CEDULA), ACTOR);
        service.create(individual(20, RNC), ACTOR);
        // The RNC only exists in another company; the national ID is already there; without a document, the name matches.
        var rows = List.of(individual(10, RNC), individual(10, CEDULA), individual(10, null));

        var check = service.importAll(10, rows, ACTOR, true);
        assertEquals(new ImportResult(1, List.of(1, 2)), check);
        assertEquals(2, repository.count());

        assertEquals(check, service.importAll(10, rows, ACTOR, false));
        assertEquals(3, repository.count());
        assertEquals(new ImportResult(0, List.of(0, 1, 2)), service.importAll(10, rows, ACTOR, false));
        assertEquals(3, repository.count());
    }

    @Test
    void importRegistersACustomerRepeatedInTheFileOnce() {
        var rows = List.of(individual(10, null), individual(10, null), individual(10, CEDULA), individual(10, CEDULA));
        assertEquals(new ImportResult(2, List.of(1, 3)), service.importAll(10, rows, ACTOR, false));
        assertEquals(2, repository.count());
    }

    @Test
    void findsByDocumentOrByNameWithinTheCompany() {
        var withTaxId = service.create(individual(10, CEDULA), ACTOR);
        var named = service.create(individual(10, null), ACTOR);
        service.create(individual(20, CEDULA), ACTOR);

        assertEquals(List.of(withTaxId.getId()),
            service.find(10, List.of(CEDULA, RNC), List.of()).stream().map(customer -> customer.getId()).toList());
        var byName = service.find(10, List.of(), List.of(named.getFullName().toUpperCase(java.util.Locale.ROOT)));
        assertEquals(java.util.Set.of(withTaxId.getId(), named.getId()),
            byName.stream().map(customer -> customer.getId()).collect(java.util.stream.Collectors.toSet()));
        assertTrue(service.find(10, List.of(), List.of()).isEmpty());
    }

    @Test
    void simultaneousImportsOfTheSameFileDoNotDuplicate() throws Exception {
        var rows = List.of(individual(10, null), individual(10, CEDULA));
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<ImportResult> task = () -> service.importAll(10, rows, ACTOR, false);
            var results = pool.invokeAll(List.of(task, task));
            assertEquals(2, results.get(0).get().newCount() + results.get(1).get().newCount());
        }
        assertEquals(2, repository.count());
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
