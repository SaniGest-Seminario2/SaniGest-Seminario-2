package com.sanigest.catalog.mappers;

import static com.sanigest.catalog.mappers.ContractValues.REQUIRED;
import static com.sanigest.catalog.mappers.ContractValues.formatAmount;
import static com.sanigest.catalog.mappers.ContractValues.formatQuantity;
import static com.sanigest.catalog.mappers.ContractValues.orEmpty;
import static com.sanigest.catalog.mappers.ContractValues.parseDate;
import static com.sanigest.catalog.mappers.ContractValues.parseMoney;
import static com.sanigest.catalog.mappers.ContractValues.parseQuantity;
import static com.sanigest.catalog.mappers.ContractValues.parseUuid;
import static com.sanigest.catalog.mappers.ContractValues.requiredQuantity;
import static com.sanigest.validation.utils.text.TextNormalizer.blankToNull;

import com.sanigest.catalog.dtos.command.ImportPriceCommand;
import com.sanigest.catalog.dtos.command.SavePriceListCommand;
import com.sanigest.catalog.dtos.query.PriceQuery;
import com.sanigest.catalog.dtos.result.ImportResult;
import com.sanigest.catalog.dtos.view.ListPrice;
import com.sanigest.catalog.dtos.view.PriceList;
import com.sanigest.catalog.dtos.view.PriceListItem;
import com.sanigest.catalog.enums.category.CustomerCategory;
import com.sanigest.catalog.exceptions.CategoryErrors;
import com.sanigest.catalog.exceptions.PriceListErrors;
import com.sanigest.contract.catalog.v1.ImportPriceListItemsRequest;
import com.sanigest.contract.catalog.v1.ImportPriceListItemsResponse;
import com.sanigest.contract.catalog.v1.ListPriceListsResponse;
import com.sanigest.contract.catalog.v1.PriceListInput;
import com.sanigest.contract.catalog.v1.PriceListResponse;
import com.sanigest.contract.catalog.v1.PriceListSummary;
import com.sanigest.contract.catalog.v1.ResolvePricesRequest;
import com.sanigest.contract.catalog.v1.ResolvePricesResponse;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.CommonErrors;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.errors.utils.ImportRows;
import com.sanigest.validation.ValidationErrors;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

/** Translates the price lists between the gRPC contract and the domain, and validates their form. */
@Component
public class PriceListGrpcMapper {

    private static final Pattern PERCENT = Pattern.compile("-?\\d{1,4}(\\.\\d{1,2})?");
    private static final String PRODUCT_NOT_FOUND = "productNotFound";

    /** @throws ServiceException INVALID_ARGUMENT with {@code field: code; ...} */
    public SavePriceListCommand toCommand(long companyId, PriceListInput values) {
        var errors = new ValidationErrors();
        String name = values.getName().strip();
        if (name.isEmpty()) errors.reject("name", REQUIRED);
        if (name.length() > SavePriceListCommand.MAX_NAME) {
            errors.reject("name", "maxCharactersExceeded(max=" + SavePriceListCommand.MAX_NAME + ")");
        }
        if (values.getItemsCount() > SavePriceListCommand.MAX_ITEMS) {
            errors.reject("items", "maxItems(max=" + SavePriceListCommand.MAX_ITEMS + ")");
            throwIfAny(errors);
        }
        var categories = new LinkedHashSet<CustomerCategory>();
        for (int i = 0; i < values.getCustomerCategoriesCount(); i++) {
            categories.add(errors.parseEnum(CustomerCategory.class, values.getCustomerCategories(i), "customerCategories[" + i + "]"));
        }
        categories.remove(null);
        var items = new ArrayList<PriceListItem>();
        for (var item : values.getItemsList()) items.add(toItem(item, "items[" + items.size() + "].", errors));
        var command = new SavePriceListCommand(requireCompanyId(companyId), name, values.getActive(),
            parseDate(values.getValidFrom(), "validFrom", errors), parseDate(values.getValidTo(), "validTo", errors),
            List.copyOf(categories), List.copyOf(items));
        throwIfAny(errors);
        return command;
    }

    /** @throws ServiceException INVALID_ARGUMENT with {@code rows[i].field: code; ...} */
    public List<ImportPriceCommand> toCommands(ImportPriceListItemsRequest request) {
        return ImportRows.map(request.getRowsList(), row -> {
            var errors = new ValidationErrors();
            var item = toItem(com.sanigest.contract.catalog.v1.PriceListItem.newBuilder().setCategoryId(row.getCategoryId())
                .setFixedPrice(row.getFixedPrice()).setPercent(row.getPercent()).setMinQuantity(row.getMinQuantity()).build(), "", errors);
            throwIfAny(errors);
            return new ImportPriceCommand(blankToNull(row.getSku()), item);
        });
    }

    public ImportPriceListItemsResponse toResponse(ImportResult result) {
        return ImportPriceListItemsResponse.newBuilder().setNewCount(result.newCount()).addAllExistingRows(result.existing()).build();
    }

    /** That it says one thing and only one of each pair is checked by {@code PriceListPolicy}. */
    private static PriceListItem toItem(com.sanigest.contract.catalog.v1.PriceListItem item, String path, ValidationErrors errors) {
        var minimum = parseQuantity(item.getMinQuantity(), path + "minQuantity", errors);
        return new PriceListItem(optionalUuid(item.getProductId(), path + "productId", PRODUCT_NOT_FOUND, errors),
            optionalUuid(item.getCategoryId(), path + "categoryId", CategoryErrors.NOT_FOUND, errors),
            item.getFixedPrice().isBlank() ? null : parseMoney(item.getFixedPrice(), path + "fixedPrice", errors),
            parsePercent(item.getPercent(), path + "percent", errors), minimum == null ? BigDecimal.ZERO : minimum);
    }

    private static BigDecimal parsePercent(String value, String field, ValidationErrors errors) {
        if (value.isBlank()) return null;
        if (!PERCENT.matcher(value.strip()).matches()) {
            errors.reject(field, "priceListPercentRange");
            return null;
        }
        return new BigDecimal(value.strip()).setScale(2);
    }

    /** An id that is not a UUID does not identify any list: NOT_FOUND, like any other nonexistent one. */
    public UUID toPriceListId(String value) {
        UUID id = parseUuid(value.strip());
        if (id == null) throw PriceListErrors.notFound();
        return id;
    }

    /** {@code null} if it is empty. */
    public UUID toOptionalPriceListId(String value) {
        var errors = new ValidationErrors();
        UUID id = optionalUuid(value, "priceListId", PriceListErrors.NOT_FOUND, errors);
        throwIfAny(errors);
        return id;
    }

    /** @throws ServiceException INVALID_ARGUMENT in {@code customerId} */
    public UUID toCustomerId(String value) {
        UUID id = parseUuid(value.strip());
        if (id == null) throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "customerId: customerNotFound");
        return id;
    }

    /** @throws ServiceException INVALID_ARGUMENT with {@code field: code; ...} */
    public PriceQuery toQuery(ResolvePricesRequest request) {
        var errors = new ValidationErrors();
        if (request.getLinesCount() > PriceQuery.MAX_LINES) errors.reject("lines", "maxItems(max=" + PriceQuery.MAX_LINES + ")");
        var category = errors.parseEnum(CustomerCategory.class, request.getCustomerCategory(), "customerCategory");
        LocalDate date = parseDate(request.getDate(), "date", errors);
        if (request.getDate().isBlank()) errors.reject("date", REQUIRED);
        var quantities = new LinkedHashMap<UUID, BigDecimal>();
        for (int i = 0; i < request.getLinesCount(); i++) {
            var line = request.getLines(i);
            UUID productId = optionalUuid(line.getProductId(), "lines[" + i + "].productId", PRODUCT_NOT_FOUND, errors);
            var quantity = requiredQuantity(line.getQuantity(), "lines[" + i + "].quantity", errors);
            if (productId != null && quantity != null) quantities.merge(productId, quantity, BigDecimal::add);
        }
        throwIfAny(errors);
        return new PriceQuery(requireCompanyId(request.getCompanyId()), toCustomerId(request.getCustomerId()), category, date, quantities);
    }

    public ListPriceListsResponse toListResponse(List<PriceList> lists) {
        return ListPriceListsResponse.newBuilder().addAllPriceLists(lists.stream().map(list -> PriceListSummary.newBuilder()
            .setId(list.id().toString()).setName(list.name()).setActive(list.active()).setValidFrom(formatDate(list.validFrom()))
            .setValidTo(formatDate(list.validTo())).addAllCustomerCategories(namesOf(list)).setItemCount(list.itemCount())
            .setCustomerCount(list.customerCount()).build()).toList()).build();
    }

    public PriceListResponse toResponse(PriceList list) {
        var values = PriceListInput.newBuilder().setName(list.name()).setActive(list.active()).setValidFrom(formatDate(list.validFrom()))
            .setValidTo(formatDate(list.validTo())).addAllCustomerCategories(namesOf(list));
        list.items().forEach(item -> values.addItems(com.sanigest.contract.catalog.v1.PriceListItem.newBuilder()
            .setProductId(toText(item.productId())).setCategoryId(toText(item.categoryId())).setFixedPrice(formatAmount(item.fixedPrice()))
            .setPercent(formatQuantity(item.percent()))
            .setMinQuantity(item.minQuantity().signum() == 0 ? "" : formatQuantity(item.minQuantity()))
            .setProductName(orEmpty(item.productName())).setProductSku(orEmpty(item.productSku()))));
        return PriceListResponse.newBuilder().setId(list.id().toString()).setCompanyId(list.companyId()).setVersion(list.version())
            .setValues(values).setCustomerCount(list.customerCount()).build();
    }

    public ResolvePricesResponse toResponse(List<ListPrice> prices) {
        return ResolvePricesResponse.newBuilder().addAllPrices(prices.stream().map(price ->
            com.sanigest.contract.catalog.v1.ListPrice.newBuilder().setProductId(price.productId().toString())
                .setUnitPrice(formatAmount(price.unitPrice())).setPriceListId(price.priceListId().toString())
                .setPriceListName(price.priceListName()).build()).toList()).build();
    }

    public long requireCompanyId(long value) {
        if (value <= 0) throw CommonErrors.invalidCompanyId();
        return value;
    }

    private static List<String> namesOf(PriceList list) {
        return list.customerCategories().stream().map(Enum::name).toList();
    }

    private static UUID optionalUuid(String value, String field, String notFound, ValidationErrors errors) {
        if (value.isBlank()) return null;
        UUID id = parseUuid(value.strip());
        if (id == null) errors.reject(field, notFound);
        return id;
    }

    private static String toText(UUID id) {
        return id == null ? "" : id.toString();
    }

    private static String formatDate(LocalDate date) {
        return date == null ? "" : date.toString();
    }

    private static void throwIfAny(ValidationErrors errors) {
        if (errors.hasErrors()) throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
    }
}
