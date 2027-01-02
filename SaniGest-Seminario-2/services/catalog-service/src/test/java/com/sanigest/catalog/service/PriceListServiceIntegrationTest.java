package com.sanigest.catalog.service;

import static com.sanigest.catalog.support.ProductCommands.dec;
import static com.sanigest.catalog.support.ProductCommands.untracked;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sanigest.catalog.config.PostgreSqlTestConfig;
import com.sanigest.catalog.dtos.command.SavePriceListCommand;
import com.sanigest.catalog.dtos.query.PriceQuery;
import com.sanigest.catalog.dtos.view.PriceList;
import com.sanigest.catalog.dtos.view.PriceListItem;
import com.sanigest.catalog.enums.category.CustomerCategory;
import com.sanigest.catalog.enums.category.SystemCategory;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

/** Price lists of a company, and the price they give to its customers, in PostgreSQL. */
@SpringBootTest(properties = {
    "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1/realms/sanigest",
    "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://127.0.0.1:1/realms/sanigest/protocol/openid-connect/certs"
})
@Import(PostgreSqlTestConfig.class)
class PriceListServiceIntegrationTest {

    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");
    private static final UUID CUSTOMER = UUID.fromString("b6d0a3c2-1e4f-4a5b-8c7d-9e0f1a2b3c4d");
    private static final LocalDate DATE = LocalDate.of(2026, 12, 20);

    @Autowired private PriceListService lists;
    @Autowired private ProductService products;
    @Autowired private JdbcTemplate jdbc;

    private UUID product;

    @BeforeEach
    void createProduct() {
        clean();
        product = products.create(untracked(10, "Papel bond", "PAP-1"), ACTOR).getId();
    }

    @AfterEach
    void clean() {
        jdbc.update("TRUNCATE price_lists, products, product_categories, product_brands, warehouses, product_sku_counters, outbox_events"
            + " CASCADE");
    }

    private static SavePriceListCommand command(long companyId, String name, List<CustomerCategory> categories, PriceListItem... items) {
        return new SavePriceListCommand(companyId, name, true, null, null, categories, List.of(items));
    }

    private PriceListItem percent(String percent, String minimum) {
        return new PriceListItem(product, null, null, dec(percent), dec(minimum));
    }

    private String price(CustomerCategory category, String quantity) {
        var prices = lists.resolve(new PriceQuery(10, CUSTOMER, category, DATE, Map.of(product, dec(quantity))));
        return prices.isEmpty() ? "own" : prices.getFirst().priceListName() + " " + prices.getFirst().unitPrice();
    }

    private static void assertRejected(ErrorCode code, String message, Executable action) {
        var exception = assertThrows(ServiceException.class, action);
        assertEquals(code, exception.getCode());
        assertEquals(message, exception.getMessage());
    }

    @Test
    void savesEverythingAndReplacesItWithTheCurrentVersion() {
        var category = new PriceListItem(null, SystemCategory.OTHER.idFor(10), dec("15.00"), null, dec("0"));
        var created = lists.create(new SavePriceListCommand(10, "Mayoristas", true, DATE, DATE.plusDays(30),
            List.of(CustomerCategory.WHOLESALE, CustomerCategory.CORPORATE), List.of(percent("-10.00", "10"), category)));

        assertEquals(List.of(CustomerCategory.CORPORATE, CustomerCategory.WHOLESALE), created.customerCategories());
        assertEquals(List.of("Papel bond", "PAP-1"), List.of(created.items().get(0).productName(), created.items().get(0).productSku()));
        assertEquals(DATE.plusDays(30), created.validTo());
        assertEquals(2, lists.list(10).getFirst().itemCount());

        // The same name and category are still its own.
        var updated = lists.update(created.id(), command(10, "Mayoristas", List.of(CustomerCategory.WHOLESALE), category), 0);
        assertEquals(List.of(1L, 1, List.of(CustomerCategory.WHOLESALE)),
            List.of(updated.version(), updated.items().size(), updated.customerCategories()));
        assertRejected(ErrorCode.ALREADY_EXISTS, "The price list was changed by another user",
            () -> lists.update(created.id(), command(10, "Mayoristas", List.of()), 0));
    }

    @Test
    void theListOfTheCustomerGoesBeforeTheOneOfTheirCategory() {
        lists.create(command(10, "Mayoristas", List.of(CustomerCategory.WHOLESALE), percent("-10", "0")));
        var own = lists.create(command(10, "Especial", List.of(), percent("-25", "10")));
        assertEquals("own", price(CustomerCategory.REGULAR, "10"));
        assertEquals("own", price(null, "10"));
        assertEquals("Mayoristas 18.00", price(CustomerCategory.WHOLESALE, "10"));

        lists.assign(10, CUSTOMER, own.id());
        assertEquals("Especial 15.00", price(CustomerCategory.WHOLESALE, "10"));
        assertEquals("Mayoristas 18.00", price(CustomerCategory.WHOLESALE, "9"));
        assertEquals(1, lists.get(10, own.id()).customerCount());

        lists.assign(10, CUSTOMER, null);
        assertTrue(lists.findOfCustomer(10, CUSTOMER).isEmpty());
        assertEquals("Mayoristas 18.00", price(CustomerCategory.WHOLESALE, "10"));
    }

    @Test
    void aCustomerHasOneListAtATime() {
        var first = lists.create(command(10, "Primera", List.of()));
        var second = lists.create(command(10, "Segunda", List.of()));
        lists.assign(10, CUSTOMER, first.id());
        lists.assign(10, CUSTOMER, second.id());
        assertEquals("Segunda", lists.findOfCustomer(10, CUSTOMER).map(PriceList::name).orElseThrow());
        assertEquals(0, lists.get(10, first.id()).customerCount());
    }

    @Test
    void anotherCompanySeesAndUsesNothingOfThisOne() {
        var list = lists.create(command(10, "Mayoristas", List.of(CustomerCategory.WHOLESALE), percent("-10", "0")));
        lists.assign(10, CUSTOMER, list.id());

        assertTrue(lists.list(20).isEmpty());
        assertTrue(lists.findOfCustomer(20, CUSTOMER).isEmpty());
        assertTrue(lists.resolve(new PriceQuery(20, CUSTOMER, CustomerCategory.WHOLESALE, DATE, Map.of(product, dec("1")))).isEmpty());
        assertRejected(ErrorCode.NOT_FOUND, "priceListNotFound", () -> lists.get(20, list.id()));
        assertRejected(ErrorCode.NOT_FOUND, "priceListNotFound", () -> lists.update(list.id(), command(20, "Otra", List.of()), 0));
        assertRejected(ErrorCode.INVALID_ARGUMENT, "priceListId: priceListNotFound", () -> lists.assign(20, CUSTOMER, list.id()));
        assertRejected(ErrorCode.INVALID_ARGUMENT, "items[0].productId: productNotFound",
            () -> lists.create(command(20, "Mayoristas", List.of(CustomerCategory.WHOLESALE), percent("-10", "0"))));
        // The name and the category are free in the other company.
        lists.create(command(20, "Mayoristas", List.of(CustomerCategory.WHOLESALE)));
    }
}
