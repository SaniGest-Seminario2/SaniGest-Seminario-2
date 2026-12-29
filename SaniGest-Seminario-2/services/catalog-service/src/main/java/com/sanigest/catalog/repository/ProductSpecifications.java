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
 * Filtros del listado. Siempre por {@code companyId}: autorizar no sustituye el filtro por empresa.
 * <p>
 * El texto busca, sin distinguir mayúsculas ni tildes, en el nombre, el SKU, el código de barras y la categoría por su nombre en
 * español. Los comodines {@code %} y {@code _} del usuario se escapan: buscan el carácter literal.
 */
public final class ProductSpecifications {

    private static final char ESCAPE = '\\';
    /** Equivalente en SQL de {@link Texts#fold} para el español, sin depender de la extensión unaccent. */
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

    /** Misma regla que {@link StockStatus#of}. Sin control de existencias, {@code currentStock} es NULL y no cumple. */
    private static Predicate stockStatus(Root<Product> root, CriteriaBuilder cb, StockStatus status) {
        Expression<BigDecimal> stock = root.get("currentStock");
        Expression<BigDecimal> minimum = cb.coalesce(root.<BigDecimal>get("minStock"), BigDecimal.ZERO);
        Predicate some = cb.greaterThan(stock, BigDecimal.ZERO);
        return switch (status) {
            case OUT_OF_STOCK -> cb.equal(stock, BigDecimal.ZERO);
            case LOW -> cb.and(some, cb.lessThan(stock, minimum));
            case AT_MINIMUM -> cb.and(some, cb.equal(stock, minimum));
            case AVAILABLE -> cb.greaterThan(stock, minimum);
        };
    }

    private static Expression<String> folded(Expression<String> column, CriteriaBuilder cb) {
        return cb.function("translate", String.class, cb.lower(column), cb.literal(ACCENTED), cb.literal(PLAIN));
    }

    static String escape(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
