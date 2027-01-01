package com.sanigest.catalog.utils.specification;

import com.sanigest.catalog.dtos.query.ProductQuery;
import com.sanigest.catalog.entity.Product;
import com.sanigest.catalog.enums.status.StockStatus;
import com.sanigest.validation.utils.text.TextNormalizer;

import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Locale;
import java.util.UUID;

import org.springframework.data.jpa.domain.Specification;

/**
 * List filters. Always by {@code companyId}: authorizing does not replace the company filter.
 * <p>
 * The text searches, ignoring case and accents, the name, the SKU, the barcode, the category and the brand. The user's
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
            if (query.withoutCost()) {
                predicates.add(criteriaBuilder.greaterThan(root.get("currentStock"), BigDecimal.ZERO));
                predicates.add(criteriaBuilder.equal(root.get("inventoryValue"), BigDecimal.ZERO));
            }
            if (!query.code().isEmpty()) {
                String code = query.code().toLowerCase(Locale.ROOT);
                predicates.add(criteriaBuilder.or(criteriaBuilder.equal(criteriaBuilder.lower(root.get("barcode")),
                    code), criteriaBuilder.equal(criteriaBuilder.lower(root.get("sku")), code)));
            }
            String text = TextNormalizer.fold(query.text());
            if (!text.isEmpty()) {
                String like = "%" + escape(text) + "%";
                var any = new ArrayList<Predicate>();
                any.add(criteriaBuilder.like(foldedText(root.get("name"), criteriaBuilder), like, ESCAPE));
                any.add(criteriaBuilder.like(foldedText(root.get("sku"), criteriaBuilder), like, ESCAPE));
                any.add(criteriaBuilder.like(foldedText(root.get("barcode"), criteriaBuilder), like, ESCAPE));
                if (!categoryIds.isEmpty()) any.add(root.get("categoryId").in(categoryIds));
                if (!brandIds.isEmpty()) any.add(root.get("brandId").in(brandIds));
                predicates.add(criteriaBuilder.or(any.toArray(Predicate[]::new)));
            }
            return criteriaBuilder.and(predicates.toArray(Predicate[]::new));
        };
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

    public static String escape(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
