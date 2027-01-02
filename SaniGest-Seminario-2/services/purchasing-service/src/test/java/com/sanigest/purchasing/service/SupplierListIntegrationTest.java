package com.sanigest.purchasing.service;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.purchasing.config.PostgreSqlTestConfig;
import com.sanigest.purchasing.dtos.command.CreateSupplierCommand;
import com.sanigest.purchasing.dtos.query.SupplierQuery;
import com.sanigest.purchasing.enums.category.SupplierCategory;
import com.sanigest.purchasing.enums.sort.SupplierSort;
import com.sanigest.purchasing.enums.status.SupplierStatus;
import com.sanigest.purchasing.enums.type.SupplierPaymentTerm;
import com.sanigest.purchasing.enums.type.SupplyType;
import com.sanigest.purchasing.repository.SupplierRepository;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/** List against a real PostgreSQL: filters, search, order, pagination and isolation by company. */
@SpringBootTest(properties = {
    "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1/realms/sanigest",
    "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://127.0.0.1:1/realms/sanigest/protocol/openid-connect/certs"
})
@Import(PostgreSqlTestConfig.class)
class SupplierListIntegrationTest {

    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");

    @Autowired private SupplierService service;
    @Autowired private SupplierRepository repository;

    @BeforeEach
    void seed() {
        repository.deleteAll();
        create(10, "OfiCentro Dominicana", "401007551", "Laura Méndez", "(809) 555-0118",
            SupplierCategory.MATERIALS_AND_SUPPLIES, SupplierStatus.ACTIVE);
        create(10, "Servicios Técnicos del Este", null, "Rafael Gil", "(829) 555-0168",
            SupplierCategory.TECHNOLOGY_EQUIPMENT, SupplierStatus.ACTIVE);
        create(10, "comercial La Duarte", "00113918205", null, null, SupplierCategory.MAINTENANCE,
            SupplierStatus.INACTIVE);
        create(10, "100% Limpio_SRL", null, null, null, null, SupplierStatus.ACTIVE);
        create(20, "OfiCentro Dominicana", "401007551", "Otra empresa", null, null, SupplierStatus.ACTIVE);
    }

    @Test
    void listsOnlyTheCompanySuppliersSortedByNameIgnoringCase() {
        assertEquals(List.of("100% Limpio_SRL", "comercial La Duarte", "OfiCentro Dominicana",
            "Servicios Técnicos del Este"), names(query("", null, SupplierSort.NAME_ASC, 0, 20)));
    }

    @Test
    void searchesNameContactPhoneTaxIdAndCategory() {
        assertEquals(List.of("OfiCentro Dominicana"), names(query("ofi", null)));
        assertEquals(List.of("Servicios Técnicos del Este"), names(query("rafael", null)));
        assertEquals(List.of("OfiCentro Dominicana"), names(query("555-0118", null)));
        assertEquals(List.of("comercial La Duarte"), names(query("001-1391820", null)));
        assertEquals(List.of("comercial La Duarte"), names(query("mantenimiento", null)));
        assertEquals(List.of("comercial La Duarte"), names(query("maintenance", null)));
        assertEquals(List.of("Servicios Técnicos del Este"), names(query("tecnologicos", null)));
    }

    @Test
    void userWildcardsAreLiteral() {
        assertEquals(List.of("100% Limpio_SRL"), names(query("100%", null)));
        assertEquals(List.of("100% Limpio_SRL"), names(query("o_s", null)));
        assertTrue(names(query("%", null)).equals(List.of("100% Limpio_SRL")));
    }

    @Test
    void filtersByStatus() {
        assertEquals(List.of("comercial La Duarte"), names(query("", SupplierStatus.INACTIVE)));
        assertEquals(3, names(query("", SupplierStatus.ACTIVE)).size());
    }

    @Test
    void paginatesAndSortsByCreationDate() {
        var first = service.list(query("", null, SupplierSort.CREATED_AT_DESC, 0, 3), Set.of(),
            (supplier, owed) -> supplier.getName());
        assertEquals(4, first.totalElements());
        assertEquals(2, first.totalPages());
        assertEquals(List.of("100% Limpio_SRL", "comercial La Duarte", "Servicios Técnicos del Este"), first.items());
        var second = service.list(query("", null, SupplierSort.CREATED_AT_DESC, 1, 3), Set.of(),
            (supplier, owed) -> supplier.getName());
        assertEquals(List.of("OfiCentro Dominicana"), second.items());
    }

    private void create(long company, String name, String taxId, String contact, String phone,
            SupplierCategory category, SupplierStatus status) {
        service.create(new CreateSupplierCommand(company, name, taxId, contact, phone, null, null, SupplyType.BOTH,
            category, SupplierPaymentTerm.CASH, null, status, null), ACTOR);
    }

    private static SupplierQuery query(String text, SupplierStatus status) {
        return query(text, status, SupplierSort.NAME_ASC, 0, 20);
    }

    private static SupplierQuery query(String text, SupplierStatus status, SupplierSort sort, int page, int size) {
        return new SupplierQuery(10, page, size, text, status, sort);
    }

    private List<String> names(SupplierQuery query) {
        return service.list(query, Set.of(), (supplier, owed) -> supplier.getName()).items();
    }
}
