package com.sanigest.catalog.service;

import com.sanigest.catalog.dtos.command.ImportPriceCommand;
import com.sanigest.catalog.dtos.command.SavePriceListCommand;
import com.sanigest.catalog.dtos.query.PriceQuery;
import com.sanigest.catalog.dtos.result.ImportResult;
import com.sanigest.catalog.dtos.view.ListPrice;
import com.sanigest.catalog.dtos.view.PriceList;
import com.sanigest.catalog.dtos.view.PriceListItem;
import com.sanigest.catalog.dtos.view.ProductCategory;
import com.sanigest.catalog.exceptions.PriceListErrors;
import com.sanigest.catalog.policy.PriceListPolicy;
import com.sanigest.catalog.policy.SalePricePolicy;
import com.sanigest.catalog.repository.CategoryRepository;
import com.sanigest.catalog.repository.PriceListRepository;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.errors.utils.ImportRows;
import com.sanigest.validation.ValidationErrors;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** A company's price lists, and the price they give to each customer. */
@Service
public class PriceListService {

    private final PriceListRepository lists;
    private final CategoryRepository categories;

    public PriceListService(PriceListRepository lists, CategoryRepository categories) {
        this.lists = lists;
        this.categories = categories;
    }

    /** Without their prices. */
    @Transactional(readOnly = true)
    public List<PriceList> list(long companyId) {
        return lists.list(companyId);
    }

    /** Without its prices; empty if the customer has none of their own. */
    @Transactional(readOnly = true)
    public Optional<PriceList> findOfCustomer(long companyId, UUID customerId) {
        return lists.findOfCustomer(companyId, customerId);
    }

    @Transactional(readOnly = true)
    public PriceList get(long companyId, UUID id) {
        return lists.find(companyId, id).map(list -> list.withItems(lists.findItems(id))).orElseThrow(PriceListErrors::notFound);
    }

    @Transactional
    public PriceList create(SavePriceListCommand values) {
        check(values, null);
        UUID id = UUID.randomUUID();
        lists.insert(id, values);
        return get(values.companyId(), id);
    }

    /** The documents already saved keep their prices. */
    @Transactional
    public PriceList update(UUID id, SavePriceListCommand values, long expectedVersion) {
        check(values, id);
        var current = lists.find(values.companyId(), id).orElseThrow(PriceListErrors::notFound);
        if (current.version() != expectedVersion) throw PriceListErrors.versionConflict();
        lists.update(id, values);
        return get(values.companyId(), id);
    }

    /**
     * Adds the prices of a file, all or none. One for the same item from the same quantity replaces the one the list had; an identical
     * one is skipped. The errors of a row go in {@code rows[i]}.
     *
     * @param validateOnly checks without recording anything
     */
    @Transactional
    public ImportResult importItems(long companyId, UUID id, List<ImportPriceCommand> rows, boolean validateOnly) {
        lists.lock(companyId);
        categories.ensureSystemCategories(companyId);
        var list = get(companyId, id);
        var products = lists.findProductsBySku(companyId, rows.stream().map(ImportPriceCommand::sku).filter(Objects::nonNull)
            .map(PriceListService::skuKey).collect(Collectors.toSet()));
        var ownCategories = categories.list(companyId).stream().map(ProductCategory::id).collect(Collectors.toSet());
        var items = new ArrayList<>(list.items());
        var existing = new ArrayList<Integer>();
        var imported = ImportRows.map(rows, row -> toItem(row, products, ownCategories));
        for (int i = 0; i < imported.size(); i++) {
            var item = imported.get(i);
            var previous = items.stream().filter(item::replaces).findFirst();
            if (previous.isEmpty()) items.add(item);
            else if (item.hasSameValue(previous.get())) existing.add(i);
            else items.set(items.indexOf(previous.get()), item);
        }
        if (items.size() > SavePriceListCommand.MAX_ITEMS) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "items: maxItems(max=" + SavePriceListCommand.MAX_ITEMS + ")");
        }
        if (!validateOnly && existing.size() < rows.size()) {
            lists.update(id, new SavePriceListCommand(companyId, list.name(), list.active(), list.validFrom(), list.validTo(),
                list.customerCategories(), items));
        }
        return new ImportResult(rows.size() - existing.size(), existing);
    }

    /** @throws ServiceException INVALID_ARGUMENT with {@code field: code; ...} */
    private static PriceListItem toItem(ImportPriceCommand row, Map<String, UUID> products, Set<UUID> categories) {
        var errors = new ValidationErrors();
        UUID productId = row.sku() == null ? null : products.get(skuKey(row.sku()));
        if (row.sku() != null && productId == null) errors.reject("sku", PriceListPolicy.PRODUCT_NOT_FOUND);
        var item = row.price().withProduct(productId);
        if (!errors.hasErrors()) PriceListPolicy.checkItem(item, "", Set.copyOf(products.values()), categories, errors);
        if (errors.hasErrors()) throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
        return item;
    }

    private static String skuKey(String sku) {
        return sku.toLowerCase(Locale.ROOT);
    }

    private void check(SavePriceListCommand values, UUID id) {
        long companyId = values.companyId();
        lists.lock(companyId);
        categories.ensureSystemCategories(companyId);
        var others = lists.list(companyId).stream().filter(list -> !list.id().equals(id)).toList();
        var products = values.items().stream().map(PriceListItem::productId).filter(Objects::nonNull).collect(Collectors.toSet());
        PriceListPolicy.check(values, others, lists.findExistingProducts(companyId, products),
            categories.list(companyId).stream().map(ProductCategory::id).collect(Collectors.toSet()));
    }

    /** @param listId {@code null}: the customer is left without one of their own */
    @Transactional
    public void assign(long companyId, UUID customerId, UUID listId) {
        if (listId == null) {
            lists.unassign(companyId, customerId);
            return;
        }
        if (lists.find(companyId, listId).isEmpty()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "priceListId: " + PriceListErrors.NOT_FOUND);
        }
        lists.assign(companyId, customerId, listId);
    }

    /** Only of the items that have a price in some list. */
    @Transactional(readOnly = true)
    public List<ListPrice> resolve(PriceQuery query) {
        long companyId = query.companyId();
        var products = lists.findProducts(companyId, query.quantities().keySet());
        var ofCategory = query.customerCategory() == null ? Optional.<PriceList>empty()
            : lists.findOfCategory(companyId, query.customerCategory());
        var inOrder = Stream.of(lists.findOfCustomer(companyId, query.customerId()), ofCategory).flatMap(Optional::stream)
            .map(list -> list.withItems(lists.findItemsFor(list.id(), products))).toList();
        return products.stream().flatMap(product ->
            SalePricePolicy.resolve(product, query.quantities().get(product.id()), query.date(), inOrder).stream()).toList();
    }
}
