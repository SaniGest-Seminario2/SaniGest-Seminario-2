package com.sanigest.catalog.utils.specification;

import com.sanigest.catalog.dtos.query.ProductQuery;
import com.sanigest.catalog.entity.Product;
import com.sanigest.catalog.entity.embeddable.UnitConversion;
import com.sanigest.catalog.enums.filter.VariantFilter;
import com.sanigest.catalog.enums.status.StockStatus;
import com.sanigest.validation.utils.text.TextNormalizer;

import jakarta.persistence.criteria.CommonAbstractCriteria;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.data.jpa.domain.Specification;

/**
 * List filters. Always by {@code companyId}: authorizing does not replace the company filter.
 * <p>
 * The text searches, ignoring case and accents, the name, the SKU, the barcode, the category and the brand. The code, also the barcode
 * of each of its units. The user's
 * {@code %} and {@code _} wildcards are escaped: they search for the literal character.
 */
public final class ProductSpecifications {

    private static final char ESCAPE = '\\';
    /** SQL equivalent of {@link TextNormalizer#fold} for Spanish, without depending on the unaccent extension. */
    private static final String ACCENTED = "áéíóúüñÁÉÍÓÚÜÑ";
    private static final String PLAIN = "aeiouunaeiouun";

    private ProductSpecifications() {}

    /**
     * @param categoryIds categories whose name matches the text, and their subcategories
     * @param brandIds    brands whose name matches the text
     */
    public static Specification<Product> matching(ProductQuery query, Collection<UUID> categoryIds, Collection<UUID> brandIds) {
        return (root, criteria, criteriaBuilder) -> {
            var predicates = new ArrayList<Predicate>();
            predicates.add(criteriaBuilder.equal(root.get("companyId"), query.companyId()));
            if (query.type() != null) {
                predicates.add(criteriaBuilder.equal(root.get("type"), query.type()));
            }
            if (query.status() != null) {
                predicates.add(criteriaBuilder.equal(root.get("status"), query.status()));
            }
            if (query.stockStatus() != null) {
                predicates.add(stockStatus(root, criteriaBuilder, query.stockStatus()));
            }
            if (query.parentId() != null) {
                predicates.add(criteriaBuilder.equal(root.get("parentId"), query.parentId()));
            }
            if (query.variants() == VariantFilter.SELLABLE) {
                predicates.add(criteriaBuilder.or(root.get("parentId").isNotNull(), root.get("attributes").isNull()));
            }
            if (query.withoutCost()) {
                predicates.add(criteriaBuilder.greaterThan(root.get("currentStock"), BigDecimal.ZERO));
                predicates.add(criteriaBuilder.equal(root.get("inventoryValue"), BigDecimal.ZERO));
            }
            if (!query.code().isEmpty()) {
                String code = query.code().toLowerCase(Locale.ROOT);
                predicates.add(criteriaBuilder.or(criteriaBuilder.equal(criteriaBuilder.lower(root.get("barcode")),
                    code), criteriaBuilder.equal(criteriaBuilder.lower(root.get("sku")), code), hasUnit(root, criteria,
                        criteriaBuilder, barcode -> criteriaBuilder.equal(criteriaBuilder.lower(barcode), code))));
            }
            String text = TextNormalizer.fold(query.text());
            if (!text.isEmpty()) {
                String like = "%" + escape(text) + "%";
                predicates.add(matchesText(root, criteria, criteriaBuilder, like, categoryIds, brandIds));
                if (query.groupsVariants()) {
                    // A variant comes only for what is its own, like its SKU or its color: for the rest, its parent does.
                    var parents = criteria.subquery(Integer.class);
                    var parent = parents.from(Product.class);
                    parents.select(criteriaBuilder.literal(1)).where(criteriaBuilder.equal(parent.get("id"), root.get("parentId")),
                        matchesText(parent, criteria, criteriaBuilder, like, categoryIds, brandIds));
                    predicates.add(criteriaBuilder.not(criteriaBuilder.exists(parents)));
                }
            } else if (query.groupsVariants()) {
                predicates.add(root.get("parentId").isNull());
            }
            return criteriaBuilder.and(predicates.toArray(Predicate[]::new));
        };
    }

    private static Predicate matchesText(Root<Product> root, CommonAbstractCriteria criteria, CriteriaBuilder criteriaBuilder, String like,
            Collection<UUID> categoryIds, Collection<UUID> brandIds) {
        var fields = new ArrayList<Predicate>();
        for (String field : List.of("name", "sku", "barcode")) {
            fields.add(criteriaBuilder.like(foldedText(root.get(field), criteriaBuilder), like, ESCAPE));
        }
        fields.add(hasUnit(root, criteria, criteriaBuilder,
            barcode -> criteriaBuilder.like(foldedText(barcode, criteriaBuilder), like, ESCAPE)));
        if (!categoryIds.isEmpty()) fields.add(root.get("categoryId").in(categoryIds));
        if (!brandIds.isEmpty()) fields.add(root.get("brandId").in(brandIds));
        return criteriaBuilder.or(fields.toArray(Predicate[]::new));
    }

    /** Whether the barcode of one of its units matches. */
    private static Predicate hasUnit(Root<Product> root, CommonAbstractCriteria criteria, CriteriaBuilder criteriaBuilder,
            Function<Expression<String>, Predicate> matches) {
        var units = criteria.subquery(Integer.class);
        var product = units.from(Product.class);
        var unit = product.<Product, UnitConversion>join("units");
        units.select(criteriaBuilder.literal(1)).where(criteriaBuilder.equal(product.get("id"), root.get("id")),
            matches.apply(unit.get("barcode")));
        return criteriaBuilder.exists(units);
    }

    /** Same rule as {@link StockStatus#of}. Without stock tracking, {@code currentStock} is NULL and does not match. */
    private static Predicate stockStatus(Root<Product> root, CriteriaBuilder criteriaBuilder, StockStatus status) {
        Expression<BigDecimal> stock = root.get("currentStock");
        Expression<BigDecimal> minimum = criteriaBuilder.coalesce(root.<BigDecimal>get("minStock"), BigDecimal.ZERO);
        Predicate some = criteriaBuilder.greaterThan(stock, BigDecimal.ZERO);
        return switch (status) {
            case OUT_OF_STOCK -> criteriaBuilder.lessThanOrEqualTo(stock, BigDecimal.ZERO);
            case LOW -> criteriaBuilder.and(some, criteriaBuilder.lessThan(stock, minimum));
            case AT_MINIMUM -> criteriaBuilder.and(some, criteriaBuilder.equal(stock, minimum));
            case AVAILABLE -> criteriaBuilder.greaterThan(stock, minimum);
        };
    }

    private static Expression<String> foldedText(Expression<String> column, CriteriaBuilder criteriaBuilder) {
        return criteriaBuilder.function("translate", String.class, criteriaBuilder.lower(column),
            criteriaBuilder.literal(ACCENTED), criteriaBuilder.literal(PLAIN));
    }

    /** The same, for a query written by hand. {@code column}: never something the user sends. */
    public static String foldedSql(String column) {
        return "translate(lower(" + column + "), '" + ACCENTED + "', '" + PLAIN + "')";
    }

    /**
     * Whether the product {@code p} of a query written by hand matches the parameter {@code :text}: by name, SKU, or barcode, its own or
     * of one of its units.
     *
     * @param others columns of the query that also count. Never something the user sends
     */
    public static String matchesTextSql(String... others) {
        String like = " LIKE :text ESCAPE '\\'";
        return Stream.concat(Stream.of(others), Stream.of("p.name", "p.sku", "p.barcode")).map(column -> foldedSql(column) + like)
            .collect(Collectors.joining(" OR ", "(", " OR EXISTS (SELECT 1 FROM product_units u WHERE u.company_id = p.company_id"
                + " AND u.product_id = p.id AND " + foldedSql("u.barcode") + like + "))"));
    }

    public static String escape(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
