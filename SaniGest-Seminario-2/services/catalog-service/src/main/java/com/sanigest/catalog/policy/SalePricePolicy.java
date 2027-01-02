package com.sanigest.catalog.policy;

import com.sanigest.catalog.dtos.view.ListPrice;
import com.sanigest.catalog.dtos.view.PriceList;
import com.sanigest.catalog.dtos.view.PriceListItem;
import com.sanigest.catalog.dtos.view.PricedProduct;
import com.sanigest.catalog.utils.calculator.ProductPricing;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Which price a customer pays for an item. Every document asks here, so that they agree: the first list that says something about the
 * item decides, and the others are not looked at.
 */
public final class SalePricePolicy {

    private static final int DOES_NOT_APPLY = Integer.MAX_VALUE;

    private SalePricePolicy() {}

    /**
     * @param lists    in the order in which they decide: the customer's own one and the one of their category
     * @param quantity units of the item in the whole document
     * @return empty if no list has a price for it: its own one applies
     */
    public static Optional<ListPrice> resolve(PricedProduct product, BigDecimal quantity, LocalDate date, List<PriceList> lists) {
        return lists.stream().filter(list -> isValidOn(list, date))
            .flatMap(list -> choose(product, quantity, list).map(item -> new ListPrice(product.id(), priceOf(product, item), list.id(),
                list.name())).stream())
            .findFirst();
    }

    private static boolean isValidOn(PriceList list, LocalDate date) {
        return list.active() && (list.validFrom() == null || !date.isBefore(list.validFrom()))
            && (list.validTo() == null || !date.isAfter(list.validTo()));
    }

    /** The one closest to the item and, among those, the one with the largest minimum it reaches. */
    private static Optional<PriceListItem> choose(PricedProduct product, BigDecimal quantity, PriceList list) {
        return list.items().stream()
            .filter(item -> distance(product, item) != DOES_NOT_APPLY && item.minQuantity().compareTo(quantity) <= 0)
            .min(Comparator.comparingInt((PriceListItem item) -> distance(product, item))
                .thenComparing(PriceListItem::minQuantity, Comparator.reverseOrder()));
    }

    /** The item itself, then the one it is a variant of, its category and its main category. */
    private static int distance(PricedProduct product, PriceListItem item) {
        if (item.productId() != null) {
            return item.productId().equals(product.id()) ? 0 : Objects.equals(item.productId(), product.parentId()) ? 1 : DOES_NOT_APPLY;
        }
        return Objects.equals(item.categoryId(), product.categoryId()) ? 2
            : Objects.equals(item.categoryId(), product.mainCategoryId()) ? 3 : DOES_NOT_APPLY;
    }

    private static BigDecimal priceOf(PricedProduct product, PriceListItem item) {
        return item.fixedPrice() != null ? item.fixedPrice() : ProductPricing.adjust(product.price(), item.percent());
    }
}
