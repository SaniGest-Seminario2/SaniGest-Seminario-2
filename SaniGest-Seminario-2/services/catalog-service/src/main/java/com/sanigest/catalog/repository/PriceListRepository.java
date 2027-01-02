package com.sanigest.catalog.repository;

import com.sanigest.catalog.dtos.command.SavePriceListCommand;
import com.sanigest.catalog.dtos.view.PriceList;
import com.sanigest.catalog.dtos.view.PriceListItem;
import com.sanigest.catalog.dtos.view.PricedProduct;
import com.sanigest.catalog.enums.category.CustomerCategory;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** A company's price lists, their prices and who they are for. */
@Repository
@Transactional(propagation = Propagation.MANDATORY)
public class PriceListRepository {

    /** Without the prices themselves, only how many. */
    private static final String SELECT = """
        SELECT l.id, l.company_id, l.name, l.active, l.valid_from, l.valid_to, l.version,
               ARRAY(SELECT c.customer_category FROM price_list_customer_categories c WHERE c.list_id = l.id
                     ORDER BY c.customer_category) AS customer_categories,
               (SELECT COUNT(*) FROM price_list_items i WHERE i.list_id = l.id) AS item_count,
               (SELECT COUNT(*) FROM price_list_customers c WHERE c.list_id = l.id) AS customer_count
        FROM price_lists l WHERE l.company_id = :companyId
        """;

    private final JdbcClient jdbc;
    private final JdbcTemplate batches;

    public PriceListRepository(JdbcClient jdbc, JdbcTemplate batches) {
        this.jdbc = jdbc;
        this.batches = batches;
    }

    /** Until the end of the transaction, nobody else writes the company's lists: the rules of one depend on the others. */
    public void lock(long companyId) {
        jdbc.sql("SELECT CAST(pg_advisory_xact_lock(hashtextextended(:key, 0)) AS text)").param("key", "price-lists:" + companyId)
            .query(String.class).optional();
    }

    public List<PriceList> list(long companyId) {
        return jdbc.sql(SELECT + "ORDER BY LOWER(l.name), l.id").param("companyId", companyId).query(PriceListRepository::map).list();
    }

    public Optional<PriceList> find(long companyId, UUID id) {
        return jdbc.sql(SELECT + "AND l.id = :id").param("companyId", companyId).param("id", id).query(PriceListRepository::map)
            .optional();
    }

    public Optional<PriceList> findOfCustomer(long companyId, UUID customerId) {
        return jdbc.sql(SELECT + "AND l.id = (SELECT list_id FROM price_list_customers WHERE company_id = :companyId AND customer_id = :id)")
            .param("companyId", companyId).param("id", customerId).query(PriceListRepository::map).optional();
    }

    public Optional<PriceList> findOfCategory(long companyId, CustomerCategory category) {
        return jdbc.sql(SELECT + """
                AND l.id = (SELECT list_id FROM price_list_customer_categories
                            WHERE company_id = :companyId AND customer_category = :category)
                """)
            .param("companyId", companyId).param("category", category.name()).query(PriceListRepository::map).optional();
    }

    public List<PriceListItem> findItems(UUID listId) {
        return jdbc.sql("""
                SELECT i.product_id, i.category_id, i.fixed_price, i.percent, i.min_quantity, p.name, p.sku
                FROM price_list_items i LEFT JOIN products p ON p.id = i.product_id
                WHERE i.list_id = :listId ORDER BY i.position
                """)
            .param("listId", listId).query(PriceListRepository::mapItem).list();
    }

    /** Only the prices that can be for one of the products. */
    public List<PriceListItem> findItemsFor(UUID listId, Collection<PricedProduct> products) {
        var productIds = new HashSet<UUID>();
        var categoryIds = new HashSet<UUID>();
        products.forEach(product -> {
            productIds.addAll(Arrays.asList(product.id(), product.parentId()));
            categoryIds.addAll(Arrays.asList(product.categoryId(), product.mainCategoryId()));
        });
        return jdbc.sql("""
                SELECT i.product_id, i.category_id, i.fixed_price, i.percent, i.min_quantity, NULL AS name, NULL AS sku
                FROM price_list_items i
                WHERE i.list_id = :listId AND (i.product_id = ANY (:products) OR i.category_id = ANY (:categories))
                """)
            .param("listId", listId).param("products", productIds.toArray(UUID[]::new))
            .param("categories", categoryIds.toArray(UUID[]::new)).query(PriceListRepository::mapItem).list();
    }

    public List<PricedProduct> findProducts(long companyId, Collection<UUID> ids) {
        return jdbc.sql("""
                SELECT p.id, p.parent_id, p.category_id, c.parent_id AS main_category_id, p.price
                FROM products p LEFT JOIN product_categories c ON c.id = p.category_id
                WHERE p.company_id = :companyId AND p.id = ANY (:ids)
                """)
            .param("companyId", companyId).param("ids", ids.toArray(UUID[]::new))
            .query((resultSet, row) -> new PricedProduct(resultSet.getObject("id", UUID.class),
                resultSet.getObject("parent_id", UUID.class), resultSet.getObject("category_id", UUID.class),
                resultSet.getObject("main_category_id", UUID.class), resultSet.getBigDecimal("price")))
            .list();
    }

    public Set<UUID> findExistingProducts(long companyId, Collection<UUID> ids) {
        return new HashSet<>(jdbc.sql("SELECT id FROM products WHERE company_id = :companyId AND id = ANY (:ids)")
            .param("companyId", companyId).param("ids", ids.toArray(UUID[]::new)).query(UUID.class).list());
    }

    /** @param skus in lowercase, as it returns them */
    public Map<String, UUID> findProductsBySku(long companyId, Collection<String> skus) {
        return jdbc.sql("SELECT LOWER(sku) AS sku, id FROM products WHERE company_id = :companyId AND LOWER(sku) = ANY (:skus)")
            .param("companyId", companyId).param("skus", skus.toArray(String[]::new))
            .query((row, index) -> Map.entry(row.getString("sku"), row.getObject("id", UUID.class)))
            .stream().collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    public void insert(UUID id, SavePriceListCommand values) {
        jdbc.sql("""
                INSERT INTO price_lists (id, company_id, name, active, valid_from, valid_to)
                VALUES (:id, :companyId, :name, :active, :validFrom, :validTo)
                """)
            .param("id", id).param("companyId", values.companyId()).param("name", values.name()).param("active", values.active())
            .param("validFrom", values.validFrom(), Types.DATE).param("validTo", values.validTo(), Types.DATE).update();
        insertDetails(id, values);
    }

    public void update(UUID id, SavePriceListCommand values) {
        jdbc.sql("""
                UPDATE price_lists SET name = :name, active = :active, valid_from = :validFrom, valid_to = :validTo, version = version + 1
                WHERE id = :id AND company_id = :companyId
                """)
            .param("id", id).param("companyId", values.companyId()).param("name", values.name()).param("active", values.active())
            .param("validFrom", values.validFrom(), Types.DATE).param("validTo", values.validTo(), Types.DATE).update();
        jdbc.sql("DELETE FROM price_list_items WHERE list_id = :id").param("id", id).update();
        jdbc.sql("DELETE FROM price_list_customer_categories WHERE list_id = :id").param("id", id).update();
        insertDetails(id, values);
    }

    private void insertDetails(UUID id, SavePriceListCommand values) {
        var rows = new ArrayList<Object[]>();
        for (var item : values.items()) {
            rows.add(new Object[] {id, rows.size(), values.companyId(), item.productId(), item.categoryId(), item.fixedPrice(),
                item.percent(), item.minQuantity()});
        }
        batches.batchUpdate("""
            INSERT INTO price_list_items (list_id, position, company_id, product_id, category_id, fixed_price, percent, min_quantity)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            """, rows, new int[] {Types.OTHER, Types.INTEGER, Types.BIGINT, Types.OTHER, Types.OTHER, Types.NUMERIC, Types.NUMERIC,
                Types.NUMERIC});
        for (var category : values.customerCategories()) {
            jdbc.sql("INSERT INTO price_list_customer_categories (company_id, customer_category, list_id) VALUES (:companyId, :category, :id)")
                .param("companyId", values.companyId()).param("category", category.name()).param("id", id).update();
        }
    }

    public void assign(long companyId, UUID customerId, UUID listId) {
        jdbc.sql("""
                INSERT INTO price_list_customers (company_id, customer_id, list_id) VALUES (:companyId, :customerId, :listId)
                ON CONFLICT (company_id, customer_id) DO UPDATE SET list_id = EXCLUDED.list_id
                """)
            .param("companyId", companyId).param("customerId", customerId).param("listId", listId).update();
    }

    public void unassign(long companyId, UUID customerId) {
        jdbc.sql("DELETE FROM price_list_customers WHERE company_id = :companyId AND customer_id = :customerId")
            .param("companyId", companyId).param("customerId", customerId).update();
    }

    private static PriceList map(ResultSet resultSet, int row) throws SQLException {
        var categories = Arrays.stream((String[]) resultSet.getArray("customer_categories").getArray()).map(CustomerCategory::valueOf)
            .toList();
        return new PriceList(resultSet.getObject("id", UUID.class), resultSet.getLong("company_id"), resultSet.getString("name"),
            resultSet.getBoolean("active"), resultSet.getObject("valid_from", java.time.LocalDate.class),
            resultSet.getObject("valid_to", java.time.LocalDate.class), resultSet.getLong("version"), categories, List.of(),
            resultSet.getInt("item_count"), resultSet.getInt("customer_count"));
    }

    private static PriceListItem mapItem(ResultSet resultSet, int row) throws SQLException {
        return new PriceListItem(resultSet.getObject("product_id", UUID.class), resultSet.getObject("category_id", UUID.class),
            resultSet.getBigDecimal("fixed_price"), resultSet.getBigDecimal("percent"), resultSet.getBigDecimal("min_quantity"),
            resultSet.getString("name"), resultSet.getString("sku"));
    }
}
