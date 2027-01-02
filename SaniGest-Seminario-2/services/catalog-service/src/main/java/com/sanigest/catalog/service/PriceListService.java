package com.sanigest.catalog.service;

import com.sanigest.catalog.dtos.command.SavePriceListCommand;
import com.sanigest.catalog.dtos.query.PriceQuery;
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

import java.util.List;
import java.util.Objects;
import java.util.Optional;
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
