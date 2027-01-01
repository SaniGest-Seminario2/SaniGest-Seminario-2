package com.sanigest.catalog.policy;

import com.sanigest.catalog.dtos.command.NewVariant;
import com.sanigest.catalog.dtos.view.ProductAttribute;
import com.sanigest.catalog.entity.Product;
import com.sanigest.catalog.enums.type.ProductType;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.validation.ValidationErrors;
import com.sanigest.validation.utils.text.TextNormalizer;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/** Rules of the variants of an item and of the attributes that tell them apart. */
public final class VariantPolicy {

    public static final int MAX_ATTRIBUTES = 3;
    public static final int MAX_TEXT = 50;
    public static final int MAX_VARIANTS = 100;

    static final String REQUIRED = "required";
    static final String TOO_LONG = "maxCharacters(max=" + MAX_TEXT + ")";
    static final String REPEATED = "variantAttributeRepeated";
    static final String LOCKED = "variantAttributesLocked";
    static final String VALUE_UNKNOWN = "variantValueUnknown";
    static final String EXISTS = "variantExists";
    static final String SKU_TAKEN = "skuTaken";
    static final String TOO_MANY = "variantsMax(max=" + MAX_VARIANTS + ")";
    static final String ONLY_PRODUCTS = "variantsOnlyProducts";
    static final String VARIANT_OF_VARIANT = "variantOfVariant";
    static final String IN_USE = "variantParentInUse";

    private VariantPolicy() {}

    /** An item that will have variants: a product that is not one of them. */
    public static void checkParent(Product parent) {
        if (parent.getType() != ProductType.PRODUCT) throw rejected("productId", ONLY_PRODUCTS);
        if (parent.getParentId() != null) throw rejected("productId", VARIANT_OF_VARIANT);
    }

    /** Its history would stay in an item that can no longer be sold or stocked. */
    public static ServiceException parentInUse() {
        return rejected("productId", IN_USE);
    }

    /**
     * @param current the ones the parent has; empty if this is the first time
     * @throws ServiceException INVALID_ARGUMENT
     */
    public static void checkAttributes(List<ProductAttribute> current, List<ProductAttribute> requested) {
        if (requested.isEmpty() || requested.size() > MAX_ATTRIBUTES) {
            throw rejected("attributes", "countBetween(min=1|max=" + MAX_ATTRIBUTES + ")");
        }
        var errors = new ValidationErrors();
        var names = new HashSet<String>();
        for (int i = 0; i < requested.size(); i++) {
            String field = "attributes[" + i + "]";
            checkText(requested.get(i).name(), field + ".name", names, errors);
            var values = requested.get(i).values();
            if (values.isEmpty() || values.size() > MAX_VARIANTS) {
                errors.reject(field + ".values", "countBetween(min=1|max=" + MAX_VARIANTS + ")");
            }
            var seen = new HashSet<String>();
            values.forEach(value -> checkText(value, field + ".values", seen, errors));
        }
        if (!current.isEmpty() && !extend(current, requested)) errors.reject("attributes", LOCKED);
        throwIfAny(errors);
    }

    /**
     * @param existing the values of each variant the parent already has
     * @throws ServiceException INVALID_ARGUMENT
     */
    public static void checkVariants(List<ProductAttribute> attributes, Collection<List<String>> existing, List<NewVariant> variants) {
        if (variants.isEmpty()) throw rejected("variants", REQUIRED);
        if (existing.size() + variants.size() > MAX_VARIANTS) throw rejected("variants", TOO_MANY);
        var errors = new ValidationErrors();
        var combinations = new HashSet<>(existing);
        for (int i = 0; i < variants.size(); i++) {
            var values = variants.get(i).values();
            String field = "variants[" + i + "].values";
            if (!belong(values, attributes)) errors.reject(field, VALUE_UNKNOWN);
            else if (!combinations.add(values)) errors.reject(field, EXISTS);
        }
        throwIfAny(errors);
    }

    /** @param taken in lowercase, the ones of the company's items */
    public static void checkSkus(List<NewVariant> variants, Collection<String> taken) {
        var errors = new ValidationErrors();
        var seen = new HashSet<>(taken);
        for (int i = 0; i < variants.size(); i++) {
            String sku = variants.get(i).sku();
            if (sku != null && !seen.add(sku.toLowerCase(Locale.ROOT))) errors.reject("variants[" + i + "].sku", SKU_TAKEN);
        }
        throwIfAny(errors);
    }

    /** What a variant stores: each attribute with its value. */
    public static List<ProductAttribute> combine(List<ProductAttribute> attributes, List<String> values) {
        var result = new ArrayList<ProductAttribute>();
        for (int i = 0; i < attributes.size(); i++) {
            result.add(new ProductAttribute(attributes.get(i).name(), List.of(values.get(i))));
        }
        return result;
    }

    /** {@code Camiseta - M / Rojo}: documents print the name, so it has to be enough to tell them apart. */
    public static String nameOf(String parentName, List<ProductAttribute> combination) {
        return parentName + " - " + combination.stream().map(attribute -> attribute.values().getFirst()).collect(Collectors.joining(" / "));
    }

    private static boolean extend(List<ProductAttribute> current, List<ProductAttribute> requested) {
        if (current.size() != requested.size()) return false;
        for (int i = 0; i < current.size(); i++) {
            if (!current.get(i).name().equals(requested.get(i).name())
                || !requested.get(i).values().containsAll(current.get(i).values())) return false;
        }
        return true;
    }

    private static boolean belong(List<String> values, List<ProductAttribute> attributes) {
        if (values.size() != attributes.size()) return false;
        for (int i = 0; i < values.size(); i++) {
            if (!attributes.get(i).values().contains(values.get(i))) return false;
        }
        return true;
    }

    /** {@code seen}: without accents or case, because "Rojo" and "rojo" are the same color. */
    private static void checkText(String text, String field, HashSet<String> seen, ValidationErrors errors) {
        if (text.isBlank()) errors.reject(field, REQUIRED);
        else if (text.length() > MAX_TEXT) errors.reject(field, TOO_LONG);
        else if (!seen.add(TextNormalizer.fold(text))) errors.reject(field, REPEATED);
    }

    private static ServiceException rejected(String field, String error) {
        return new ServiceException(ErrorCode.INVALID_ARGUMENT, field + ": " + error);
    }

    private static void throwIfAny(ValidationErrors errors) {
        if (errors.hasErrors()) throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
    }
}
