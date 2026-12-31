package com.sanigest.catalog.repository;

import com.sanigest.catalog.dtos.ProductQuery;
import com.sanigest.catalog.entity.Product;
import com.sanigest.catalog.enums.ProductCategory;
import com.sanigest.catalog.enums.StockStatus;
import com.sanigest.catalog.utils.Texts;

import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Locale;

import org.springframework.data.jpa.domain.Specification;

/**
 * List filters. Always by {@code companyId}: authorizing does not replace the company filter.
 * <p>
 * The text searches, ignoring case and accents, the name, the SKU, the barcode and the category by its Spanish name. The user's
 * {@code %} and {@code _} wildcards are escaped: they search for the literal character.
 */
public final class ProductSpecifications {

    private static final char ESCAPE = '\\';
    /** SQL equivalent of {@link Texts#fold} for Spanish, without depending on the unaccent extension. */
    private static final String ACCENTED = "áéíóúüñÁÉÍÓÚÜÑ";
    private static final String PLAIN = "aeiouunaeiouun";

    private ProductSpecifications() {}

    public static Specification<Product> matching(ProductQuery query) {
        return (root, criteria, cb) -> {
            var predicates = new ArrayList<Predicate>();
            predicates.add(cb.equal(root.get("companyId"), query.companyId()));
            if (query.type() != null) {
                predicates.add(cb.equal(root.get("type"), query.type()));
            }
            if (query.status() != null) {
                predicates.add(cb.equal(root.get("status"), query.status()));
            }
            if (query.stockStatus() != null) {
                predicates.add(stockStatus(root, cb, query.stockStatus()));
            }
            if (query.withoutCost()) {
                predicates.add(cb.greaterThan(root.get("currentStock"), BigDecimal.ZERO));
                predicates.add(cb.equal(root.get("inventoryValue"), BigDecimal.ZERO));
            }
            if (!query.code().isEmpty()) {
                String code = query.code().toLowerCase(Locale.ROOT);
                predicates.add(cb.or(cb.equal(cb.lower(root.get("barcode")), code), cb.equal(cb.lower(root.get("sku")), code)));
            }
            String text = Texts.fold(query.text());
            if (!text.isEmpty()) {
                String like = "%" + escape(text) + "%";
                var any = new ArrayList<Predicate>();
                any.add(cb.like(folded(root.get("name"), cb), like, ESCAPE));
                any.add(cb.like(folded(root.get("sku"), cb), like, ESCAPE));
                any.add(cb.like(folded(root.get("barcode"), cb), like, ESCAPE));
                var categories = ProductCategory.matching(text);
                if (!categories.isEmpty()) {
                    any.add(root.get("category").in(categories));
                }
                predicates.add(cb.or(any.toArray(Predicate[]::new)));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
    }

    /** Same rule as {@link StockStatus#of}. Without stock tracking, {@code currentStock} is NULL and does not match. */
    private static Predicate stockStatus(Root<Product> root, CriteriaBuilder cb, StockStatus status) {
        Expression<BigDecimal> stock = root.get("currentStock");
        Expression<BigDecimal> minimum = cb.coalesce(root.<BigDecimal>get("minStock"), BigDecimal.ZERO);
        Predicate some = cb.greaterThan(stock, BigDecimal.ZERO);
        return switch (status) {
            case OUT_OF_STOCK -> cb.lessThanOrEqualTo(stock, BigDecimal.ZERO);
            case LOW -> cb.and(some, cb.lessThan(stock, minimum));
            case AT_MINIMUM -> cb.and(some, cb.equal(stock, minimum));
            case AVAILABLE -> cb.greaterThan(stock, minimum);
        };
    }

    private static Expression<String> folded(Expression<String> column, CriteriaBuilder cb) {
        return cb.function("translate", String.class, cb.lower(column), cb.literal(ACCENTED), cb.literal(PLAIN));
    }

    /** The same, for a query written by hand. {@code column}: never something the user sends. */
    public static String foldedSql(String column) {
        return "translate(lower(" + column + "), '" + ACCENTED + "', '" + PLAIN + "')";
    }

    public static String escape(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
