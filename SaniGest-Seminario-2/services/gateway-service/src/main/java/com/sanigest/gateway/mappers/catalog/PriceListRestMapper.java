package com.sanigest.gateway.mappers.catalog;

import static com.sanigest.gateway.mappers.invoice.InvoiceRestMapper.emptyToNull;

import com.sanigest.contract.catalog.v1.ImportedPrice;
import com.sanigest.contract.catalog.v1.ListPriceListsResponse;
import com.sanigest.contract.catalog.v1.PriceListInput;
import com.sanigest.contract.catalog.v1.PriceListItem;
import com.sanigest.contract.catalog.v1.PriceListResponse;
import com.sanigest.gateway.dtos.catalog.PriceListBody;
import com.sanigest.gateway.dtos.catalog.PriceListItemBody;
import com.sanigest.gateway.dtos.catalog.PriceListSummaryBody;
import com.sanigest.gateway.utils.validator.RequestValidator;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** Price lists between the JSON and the contract. */
public final class PriceListRestMapper {

    private static final Set<String> ITEM_PROPERTIES = Set.of("productId", "categoryId", "fixedPrice", "percent", "minQuantity");
    private static final int MAX_ITEMS = 1000;
    private static final int MAX_CUSTOMER_CATEGORIES = 20;

    private PriceListRestMapper() {}

    public static PriceListInput toInput(Map<String, Object> json, RequestValidator validator) {
        String name = validator.requiredText(json, "name");
        var input = PriceListInput.newBuilder().setName(name == null ? "" : name).setActive(validator.requiredBoolean(json, "active"))
            .setValidFrom(validator.optionalText(json, "validFrom")).setValidTo(validator.optionalText(json, "validTo"))
            .addAllCustomerCategories(validator.optionalTextList(json, "customerCategories", MAX_CUSTOMER_CATEGORIES));
        var items = validator.objectList(json, "items", MAX_ITEMS);
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i) != null) input.addItems(toItem(items.get(i), validator.atPath("items[" + i + "]")));
        }
        return input.build();
    }

    public static ImportedPrice toImportedPrice(Map<String, Object> row, RequestValidator validator) {
        return ImportedPrice.newBuilder().setSku(validator.optionalText(row, "sku")).setCategoryId(validator.optionalUuid(row, "categoryId"))
            .setFixedPrice(validator.optionalText(row, "fixedPrice")).setPercent(validator.optionalText(row, "percent"))
            .setMinQuantity(validator.optionalText(row, "minQuantity")).build();
    }

    private static PriceListItem toItem(Map<String, Object> item, RequestValidator validator) {
        validator.onlyAllowed(item, ITEM_PROPERTIES);
        return PriceListItem.newBuilder().setProductId(validator.optionalUuid(item, "productId"))
            .setCategoryId(validator.optionalUuid(item, "categoryId")).setFixedPrice(validator.optionalText(item, "fixedPrice"))
            .setPercent(validator.optionalText(item, "percent")).setMinQuantity(validator.optionalText(item, "minQuantity")).build();
    }

    public static List<PriceListSummaryBody> toSummaries(ListPriceListsResponse response) {
        return response.getPriceListsList().stream().map(list -> new PriceListSummaryBody(list.getId(), list.getName(), list.getActive(),
            emptyToNull(list.getValidFrom()), emptyToNull(list.getValidTo()), List.copyOf(list.getCustomerCategoriesList()),
            list.getItemCount(), list.getCustomerCount())).toList();
    }

    public static PriceListBody toPriceList(PriceListResponse list) {
        var values = list.getValues();
        return new PriceListBody(list.getId(), list.getCompanyId(), values.getName(), values.getActive(),
            emptyToNull(values.getValidFrom()), emptyToNull(values.getValidTo()), List.copyOf(values.getCustomerCategoriesList()),
            values.getItemsList().stream().map(PriceListRestMapper::toItem).toList(), list.getCustomerCount(), list.getVersion());
    }

    private static PriceListItemBody toItem(PriceListItem item) {
        return new PriceListItemBody(emptyToNull(item.getProductId()), emptyToNull(item.getProductName()),
            emptyToNull(item.getProductSku()), emptyToNull(item.getCategoryId()), emptyToNull(item.getFixedPrice()),
            emptyToNull(item.getPercent()), emptyToNull(item.getMinQuantity()));
    }
}
