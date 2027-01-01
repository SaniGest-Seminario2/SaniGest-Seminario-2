package com.sanigest.purchasing.service;

import static com.sanigest.purchasing.support.SupplierCommands.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.purchasing.config.PostgreSqlTestConfig;
import com.sanigest.purchasing.dtos.command.CreateSupplierCommand;
import com.sanigest.purchasing.dtos.command.UpdateSupplierCommand;
import com.sanigest.purchasing.dtos.result.ImportResult;
import com.sanigest.purchasing.enums.status.SupplierStatus;
import com.sanigest.purchasing.enums.type.SupplierPaymentTerm;
import com.sanigest.purchasing.enums.type.SupplyType;
import com.sanigest.purchasing.exceptions.SupplierErrors;
import com.sanigest.purchasing.repository.SupplierRepository;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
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
        var exception = assertThrows(ServiceException.class, () -> service.create(cash(10, RNC), ACTOR));
        assertEquals(ErrorCode.ALREADY_EXISTS, exception.getCode());
        assertEquals("There is already a supplier with that document in the company", exception.getMessage());
        assertEquals(1, repository.count());
    }

    @Test
    void importSkipsExistingAndRepeatedSuppliersSoRepeatingItNeverDuplicates() {
        service.create(cash(10, CEDULA), ACTOR);
        service.create(cash(20, RNC), ACTOR);
        // The RNC only exists in another company and comes twice; the national ID is already there.
        var rows = List.of(cash(10, RNC), cash(10, CEDULA), cash(10, RNC));

        var check = service.importAll(10, rows, ACTOR, true);
        assertEquals(new ImportResult(1, List.of(1, 2)), check);
        assertEquals(2, repository.count());

        assertEquals(check, service.importAll(10, rows, ACTOR, false));
        assertEquals(3, repository.count());
        assertEquals(new ImportResult(0, List.of(0, 1, 2)), service.importAll(10, rows, ACTOR, false));
        assertEquals(3, repository.count());
    }

    @Test
    void simultaneousImportsOfTheSameFileDoNotDuplicate() throws Exception {
        var rows = List.of(cash(10, RNC), cash(10, CEDULA));
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<ImportResult> task = () -> service.importAll(10, rows, ACTOR, false);
            var results = pool.invokeAll(List.of(task, task));
            assertEquals(2, results.get(0).get().newCount() + results.get(1).get().newCount());
        }
        assertEquals(2, repository.count());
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

    @Test
    void getReturnsTheSupplierOnlyWithinItsCompany() {
        var id = service.create(cash(10, RNC), ACTOR).getId();

        assertEquals(RNC, service.get(10, id).getTaxId());
        assertEquals(ErrorCode.NOT_FOUND, assertThrows(ServiceException.class, () -> service.get(20, id)).getCode());
        assertEquals(ErrorCode.NOT_FOUND,
            assertThrows(ServiceException.class, () -> service.get(10, UUID.randomUUID())).getCode());
    }

    @Test
    void updateReplacesEveryEditableFieldAndIncrementsTheVersion() {
        var created = service.create(command(10, RNC, SupplierPaymentTerm.CREDIT, 30), ACTOR);

        var updated = service.update(new UpdateSupplierCommand(created.getId(), 0, new CreateSupplierCommand(10,
            "Sol Nuevo", CEDULA, null, null, null, null, SupplyType.SERVICES, null, SupplierPaymentTerm.CASH, null,
            SupplierStatus.INACTIVE, "Nota")), ACTOR);

        var stored = service.get(10, created.getId());
        assertEquals("Sol Nuevo", stored.getName());
        assertEquals(CEDULA, stored.getTaxId());
        assertNull(stored.getContactName());
        assertNull(stored.getPhone());
        assertNull(stored.getEmail());
        assertNull(stored.getAddress());
        assertEquals(SupplyType.SERVICES, stored.getSupplyType());
        assertNull(stored.getCategory());
        assertEquals(SupplierPaymentTerm.CASH, stored.getPaymentTerm());
        assertNull(stored.getCreditTermDays());
        assertEquals(SupplierStatus.INACTIVE, stored.getStatus());
        assertEquals("Nota", stored.getNotes());
        assertEquals(1, stored.getVersion());
        assertEquals(ACTOR, stored.getCreatedBy());
        assertEquals(created.getCreatedAt(), stored.getCreatedAt());
        assertTrue(stored.getUpdatedAt().isAfter(created.getUpdatedAt()));
        // What the PUT returns is the same as what the next GET will read.
        assertEquals(stored.getVersion(), updated.getVersion());
        assertEquals(stored.getUpdatedAt(), updated.getUpdatedAt());
    }

    @Test
    void savingWithoutChangesKeepsTheVersionAndTheOwnTaxId() {
        var created = service.create(cash(10, RNC), ACTOR);
        var same = service.update(new UpdateSupplierCommand(created.getId(), 0, cash(10, RNC)), ACTOR);
        assertEquals(0, same.getVersion());
        assertEquals(created.getUpdatedAt(), same.getUpdatedAt());
    }

    @Test
    void staleVersionIsAConflictAndChangesNothing() {
        var id = service.create(cash(10, RNC), ACTOR).getId();
        service.update(new UpdateSupplierCommand(id, 0, cash(10, CEDULA)), ACTOR);

        var exception = assertThrows(ServiceException.class,
            () -> service.update(new UpdateSupplierCommand(id, 0, cash(10, null)), ACTOR));
        assertEquals(ErrorCode.ALREADY_EXISTS, exception.getCode());
        assertEquals(SupplierErrors.VERSION_CONFLICT, exception.getMessage());
        assertEquals(CEDULA, service.get(10, id).getTaxId());
    }

    @Test
    void taxIdOfAnotherSupplierOfTheCompanyIsAConflict() {
        service.create(cash(10, RNC), ACTOR);
        service.create(cash(20, CEDULA), ACTOR);
        var id = service.create(cash(10, null), ACTOR).getId();

        var exception = assertThrows(ServiceException.class,
            () -> service.update(new UpdateSupplierCommand(id, 0, cash(10, RNC)), ACTOR));
        assertEquals(ErrorCode.ALREADY_EXISTS, exception.getCode());
        assertEquals(SupplierErrors.DUPLICATE_TAX_ID, exception.getMessage());
        // The document of another company's supplier does not compete.
        assertEquals(1, service.update(new UpdateSupplierCommand(id, 0, cash(10, CEDULA)), ACTOR).getVersion());
    }

    @Test
    void cannotUpdateASupplierOfAnotherCompany() {
        var id = service.create(cash(10, RNC), ACTOR).getId();
        var exception = assertThrows(ServiceException.class,
            () -> service.update(new UpdateSupplierCommand(id, 0, cash(20, null)), ACTOR));
        assertEquals(ErrorCode.NOT_FOUND, exception.getCode());
        assertEquals(RNC, service.get(10, id).getTaxId());
    }

    @Test
    void onlyOneOfTwoConcurrentUpdatesWithTheSameVersionWins() throws Exception {
        var id = service.create(cash(10, null), ACTOR).getId();
        var start = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(concurrentUpdate(start, id, RNC));
            var second = pool.submit(concurrentUpdate(start, id, CEDULA));
            assertTrue(first.get() ^ second.get(), "only one edit must be saved");
        }
        assertEquals(1, service.get(10, id).getVersion());
    }

    private Callable<Boolean> concurrentUpdate(CyclicBarrier start, UUID id, String taxId) {
        return () -> {
            start.await();
            try {
                service.update(new UpdateSupplierCommand(id, 0, cash(10, taxId)), ACTOR);
                return true;
            } catch (ServiceException exception) {
                assertEquals(SupplierErrors.VERSION_CONFLICT, exception.getMessage());
                return false;
            }
        };
    }
}
