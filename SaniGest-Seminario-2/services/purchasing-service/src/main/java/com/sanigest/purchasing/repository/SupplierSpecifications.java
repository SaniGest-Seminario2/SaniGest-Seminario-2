package com.sanigest.purchasing.repository;

import com.sanigest.purchasing.dtos.SupplierQuery;
import com.sanigest.purchasing.entity.Supplier;
import com.sanigest.purchasing.enums.SupplierCategory;

import jakarta.persistence.criteria.Predicate;

import java.util.ArrayList;
import java.util.Locale;

import org.springframework.data.jpa.domain.Specification;

/**
 * Filtros del listado. Siempre por {@code companyId}: autorizar no sustituye el filtro por empresa.
 * <p>
 * El texto busca (sin distinguir mayúsculas) en nombre, persona de contacto y teléfono; en el documento, sin guiones
 * ni espacios (se guarda solo con dígitos); y en la categoría por su nombre en español. Los comodines {@code %} y
 * {@code _} del usuario se escapan: buscan el carácter literal.
 */
public final class SupplierSpecifications {

    private static final char ESCAPE = '\\';

    private SupplierSpecifications() {}

    public static Specification<Supplier> matching(SupplierQuery query) {
        return (root, criteria, cb) -> {
            var predicates = new ArrayList<Predicate>();
            predicates.add(cb.equal(root.get("companyId"), query.companyId()));
            if (query.status() != null) {
                predicates.add(cb.equal(root.get("status"), query.status()));
            }
            String text = query.text().strip();
            if (!text.isEmpty()) {
                String like = "%" + escape(text.toLowerCase(Locale.ROOT)) + "%";
                var any = new ArrayList<Predicate>();
                any.add(cb.like(cb.lower(root.get("name")), like, ESCAPE));
                any.add(cb.like(cb.lower(root.get("contactName")), like, ESCAPE));
                any.add(cb.like(cb.lower(root.get("phone")), like, ESCAPE));
                String digits = text.replace("-", "").replace(" ", "");
                if (!digits.isEmpty() && digits.chars().allMatch(Character::isDigit)) {
                    any.add(cb.like(root.get("taxId"), "%" + digits + "%"));
                }
                var categories = SupplierCategory.matching(text);
                if (!categories.isEmpty()) {
                    any.add(root.get("category").in(categories));
                }
                predicates.add(cb.or(any.toArray(Predicate[]::new)));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
    }

    static String escape(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
