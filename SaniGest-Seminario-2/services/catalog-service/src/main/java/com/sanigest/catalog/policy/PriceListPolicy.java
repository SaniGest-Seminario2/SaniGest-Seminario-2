package com.sanigest.catalog.policy;

import com.sanigest.catalog.dtos.command.SavePriceListCommand;
import com.sanigest.catalog.dtos.view.PriceList;
import com.sanigest.catalog.dtos.view.PriceListItem;
import com.sanigest.catalog.exceptions.CategoryErrors;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.validation.ValidationErrors;
import com.sanigest.validation.utils.text.TextNormalizer;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Rules of a company's price lists: one name each, one list per category of customers and no price said twice. */
public final class PriceListPolicy {

    static final String DUPLICATE_NAME = "priceListNameTaken";
    static final String CATEGORY_TAKEN = "priceListCategoryTaken";
    static final String TARGET = "priceListItemTarget";
    static final String VALUE = "priceListItemValue";
    static final String PERCENT_RANGE = "priceListPercentRange";
    static final String REPEATED = "priceListItemRepeated";
    public static final String PRODUCT_NOT_FOUND = "productNotFound";
    private static final BigDecimal MIN_PERCENT = new BigDecimal("-100");
    private static final BigDecimal MAX_PERCENT = new BigDecimal("1000");

    private PriceListPolicy() {}

    /**
     * @param others     the company's lists, without the one being saved
     * @param products   those of {@code values} that the company has
     * @param categories the company's
     * @throws ServiceException INVALID_ARGUMENT with {@code field: code; ...}
     */
    public static void check(SavePriceListCommand values, List<PriceList> others, Set<UUID> products, Set<UUID> categories) {
        var errors = new ValidationErrors();
        String name = TextNormalizer.fold(values.name());
        if (others.stream().anyMatch(other -> TextNormalizer.fold(other.name()).equals(name))) errors.reject("name", DUPLICATE_NAME);
        if (values.validFrom() != null && values.validTo() != null && values.validFrom().isAfter(values.validTo())) {
            errors.reject("validFrom", "fromAfterTo");
        }
        for (int i = 0; i < values.customerCategories().size(); i++) {
            var category = values.customerCategories().get(i);
            if (others.stream().anyMatch(other -> other.customerCategories().contains(category))) {
                errors.reject("customerCategories[" + i + "]", CATEGORY_TAKEN);
            }
        }
        checkItems(values, products, categories, errors);
        if (errors.hasErrors()) throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
    }

    private static void checkItems(SavePriceListCommand values, Set<UUID> products, Set<UUID> categories, ValidationErrors errors) {
        var seen = new HashSet<List<Object>>();
        for (int i = 0; i < values.items().size(); i++) {
            var item = values.items().get(i);
            String path = "items[" + i + "].";
            checkItem(item, path, products, categories, errors);
            if (!seen.add(Arrays.asList(item.productId(), item.categoryId(), item.minQuantity().stripTrailingZeros()))) {
                errors.reject(path + "minQuantity", REPEATED);
            }
        }
    }

    /**
     * A price on its own, without the others of its list.
     *
     * @param path in front of each field, empty or ending in a dot
     */
    public static void checkItem(PriceListItem item, String path, Set<UUID> products, Set<UUID> categories, ValidationErrors errors) {
        if ((item.productId() == null) == (item.categoryId() == null)) errors.reject(path + "productId", TARGET);
        else if (item.productId() != null && !products.contains(item.productId())) errors.reject(path + "productId", PRODUCT_NOT_FOUND);
        else if (item.categoryId() != null && !categories.contains(item.categoryId())) {
            errors.reject(path + "categoryId", CategoryErrors.NOT_FOUND);
        }
        if ((item.fixedPrice() == null) == (item.percent() == null)) errors.reject(path + "fixedPrice", VALUE);
        if (item.percent() != null && (item.percent().compareTo(MIN_PERCENT) < 0 || item.percent().compareTo(MAX_PERCENT) > 0)) {
            errors.reject(path + "percent", PERCENT_RANGE);
        }
    }
}
