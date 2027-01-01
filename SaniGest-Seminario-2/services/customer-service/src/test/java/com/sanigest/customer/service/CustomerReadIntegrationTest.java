package com.sanigest.customer.service;

import static com.sanigest.customer.support.CustomerCommands.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.customer.config.PostgreSqlTestConfig;
import com.sanigest.customer.dtos.query.CustomerQuery;
import com.sanigest.customer.entity.Customer;
import com.sanigest.customer.enums.sort.CustomerSort;
import com.sanigest.customer.enums.status.CustomerStatus;
import com.sanigest.customer.repository.CustomerRepository;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/** Record and list (invoicing's customer picker) against a real PostgreSQL. */
@SpringBootTest(properties = {
    "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1/realms/sanigest",
    "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://127.0.0.1:1/realms/sanigest/protocol/openid-connect/certs"
})
@Import(PostgreSqlTestConfig.class)
class CustomerReadIntegrationTest {

    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");

    @Autowired private CustomerService service;
    @Autowired private CustomerRepository repository;

    @BeforeEach
    void clean() {
        repository.deleteAll();
    }

    private static CustomerQuery query(String text, CustomerStatus status) {
        return new CustomerQuery(10, 0, 20, text, status, CustomerSort.NAME_ASC);
    }

    private List<String> names(CustomerQuery query) {
        return service.list(query, Customer::getFullName).items();
    }

    @Test
    void getIsScopedToTheCompany() {
        var customer = service.create(individual(10, CEDULA), ACTOR);

        assertEquals(customer.getId(), service.get(10, customer.getId()).getId());
        var exception = assertThrows(ServiceException.class, () -> service.get(11, customer.getId()));
        assertEquals(ErrorCode.NOT_FOUND, exception.getCode());
    }

    @Test
    void listsByNameAndSearchesNameAndTaxIdDigits() {
        var withTaxId = service.create(individual(10, CEDULA), ACTOR);
        service.create(individual(10, null), ACTOR);
        service.create(individual(11, null), ACTOR);

        var page = service.list(query("", null), Customer::getId);
        assertEquals(2, page.totalElements());

        String name = withTaxId.getFullName();
        assertTrue(names(query(name.substring(0, 3).toUpperCase(), null)).contains(name));
        String digits = CEDULA.substring(0, 3) + "-" + CEDULA.substring(3, 7);
        assertEquals(List.of(name), names(query(digits, null)));
        assertEquals(List.of(), names(query("%", null)));
        assertEquals(List.of(), names(query("", CustomerStatus.INACTIVE)));
    }
}
