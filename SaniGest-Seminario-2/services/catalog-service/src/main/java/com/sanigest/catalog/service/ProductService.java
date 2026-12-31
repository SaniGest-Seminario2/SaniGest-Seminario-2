package com.sanigest.catalog.service;

import com.sanigest.catalog.dtos.CreateProductCommand;
import com.sanigest.catalog.dtos.ImportResult;
import com.sanigest.catalog.dtos.PageResult;
import com.sanigest.catalog.dtos.ProductQuery;
import com.sanigest.catalog.dtos.ProductSummary;
import com.sanigest.catalog.dtos.UpdateProductCommand;
import com.sanigest.catalog.entity.Product;
import com.sanigest.catalog.enums.ProductSort;
import com.sanigest.catalog.inventory.Inventory;
import com.sanigest.catalog.inventory.StockSettings;
import com.sanigest.catalog.messaging.ProductCostOutbox;
import com.sanigest.catalog.policy.ProductPolicy;
import com.sanigest.catalog.repository.ProductRepository;
import com.sanigest.catalog.repository.ProductSkuCounter;
import com.sanigest.catalog.repository.ProductSpecifications;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Persistence of products and services. It makes no remote calls: {@link ProductFacade} resolves identity,
 * authorization and supplier before opening the transaction.
 */
@Service
public class ProductService {

    static final String DUPLICATE_SKU = "There is already an item with that SKU in the company";
    static final String VERSION_CONFLICT =
        "The item was changed by another user";
    /** Same message if it does not exist, if it belongs to another company or if the id is not a UUID. */
    public static final String NOT_FOUND = "The item does not exist in the company";

    private static final String UNIQUE_SKU_INDEX = "uk_products_company_sku";

    private final ProductRepository repository;
    private final ProductSkuCounter skuCounter;
    private final Inventory inventory;
    private final ProductCostOutbox costs;

    public ProductService(ProductRepository repository, ProductSkuCounter skuCounter, Inventory inventory,
            ProductCostOutbox costs) {
        this.repository = repository;
        this.skuCounter = skuCounter;
        this.inventory = inventory;
        this.costs = costs;
    }

    /**
     * The prior check gives a clear message in the usual case; the unique index {@code uk_products_company_sku} is the
     * guarantee against two concurrent creations with the same SKU. The initial stock is the first movement in the
     * history.
     */
    @Transactional
    public Product create(CreateProductCommand command, UUID actorId) {
        String sku = command.sku();
        if (sku == null) {
            sku = generateSku(command);
        } else if (repository.existsBySku(command.companyId(), sku)) {
            throw duplicateSku();
        }
        var product = save(Product.create(command, sku, actorId));
        if (product.isTrackInventory()) {
            inventory.productCreated(stockSettings(product), command.warehouseId(), product.getCurrentStock(), product.getCreatedAt());
        }
        costs.recorded(product);
        return product;
    }

    /**
     * Creation of several items in one transaction, skipping those that already exist: the same SKU or, without a SKU,
     * the same name. One repeated within {@code rows} is recorded once. A company's imports are serialized: repeating
     * one that has not finished yet does not duplicate either.
     *
     * @param validateOnly checks without recording anything
     */
    @Transactional
    public ImportResult importAll(long companyId, List<CreateProductCommand> rows, UUID actorId,
            boolean validateOnly) {
        if (!validateOnly) {
            repository.lock("import-products-" + companyId);
        }
        var skus = new HashSet<>(repository.findExistingSkus(companyId,
            rows.stream().map(CreateProductCommand::sku).filter(Objects::nonNull).map(ProductService::key).toList()));
        var names = new HashSet<>(repository.findExistingNames(companyId,
            rows.stream().filter(row -> row.sku() == null).map(row -> key(row.name())).toList()));
        var existing = new ArrayList<Integer>();
        var added = new ArrayList<CreateProductCommand>();
        for (int i = 0; i < rows.size(); i++) {
            var row = rows.get(i);
            if (row.sku() == null ? names.add(key(row.name())) : skus.add(key(row.sku()))) {
                added.add(row);
            } else {
                existing.add(i);
            }
        }
        if (!validateOnly) {
            // First the ones that come with a SKU: a generated one cannot take a later row's.
            added.sort(Comparator.comparing(row -> row.sku() == null));
            added.forEach(row -> create(row, actorId));
        }
        return new ImportResult(added.size(), existing);
    }

    private static String key(String value) {
        return value.toLowerCase(Locale.ROOT);
    }

    @Transactional(readOnly = true)
    public Product get(long companyId, UUID productId) {
        return repository.findByCompanyIdAndId(companyId, productId).orElseThrow(ProductService::notFound);
    }

    @Transactional(readOnly = true)
    public ProductSummary summary(long companyId) {
        return repository.summarize(companyId);
    }

    /**
     * Locks the row and applies optimistic concurrency with the version the client read. Saving without changes neither
     * writes nor raises the version. The immediate flush detects here a SKU recorded at the same time by another
     * transaction and leaves the new version and date in the returned entity.
     */
    @Transactional
    public Product update(UpdateProductCommand command) {
        var values = command.values();
        var product = repository.findByCompanyIdAndIdForUpdate(command.companyId(), command.productId())
            .orElseThrow(ProductService::notFound);
        if (product.getVersion() != command.expectedVersion()) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, VERSION_CONFLICT);
        }
        ProductPolicy.checkChange(product, values);
        String sku = values.sku();
        if (sku == null) {
            sku = generateSku(values);
        } else if (repository.existsBySkuInAnother(command.companyId(), sku, command.productId())) {
            throw duplicateSku();
        }
        BigDecimal cost = product.getCost();
        boolean tracked = product.isTrackInventory();
        var tracking = product.getTracking();
        product.update(values, sku);
        var saved = save(product);
        if (saved.isTrackInventory()) {
            if (tracking != saved.getTracking()) inventory.trackingChanged(saved.getId());
            inventory.settingsChanged(stockSettings(saved));
        } else if (tracked) {
            inventory.trackingStopped(saved.getCompanyId(), saved.getId());
        }
        if (cost.compareTo(saved.getCost()) != 0) costs.recorded(saved);
        return saved;
    }

    /**
     * Page of the list, already converted with {@code mapper} within the transaction. The {@code id} breaks ties in
     * the order so that pagination is stable between pages.
     */
    @Transactional(readOnly = true)
    public <T> PageResult<T> list(ProductQuery query, Function<Product, T> mapper) {
        Sort sort = query.sort() == ProductSort.CREATED_AT_DESC
            ? Sort.by(Sort.Order.desc("createdAt"), Sort.Order.asc("id"))
            : Sort.by(Sort.Order.asc("name").ignoreCase(), Sort.Order.asc("id"));
        var page = repository.findAll(ProductSpecifications.matching(query),
            PageRequest.of(query.page(), query.size(), sort));
        return PageResult.of(page, mapper);
    }

    /** Next free number: it skips the SKUs the user already typed by hand with the same form. */
    private String generateSku(CreateProductCommand command) {
        String sku;
        do {
            sku = command.type().sku(skuCounter.next(command.companyId()));
        } while (repository.existsBySku(command.companyId(), sku));
        return sku;
    }

    private static StockSettings stockSettings(Product product) {
        return new StockSettings(product.getCompanyId(), product.getId(), product.getMinStock(), product.getMaxStock(),
            product.getLocation());
    }

    private Product save(Product product) {
        try {
            return repository.saveAndFlush(product);
        } catch (DataIntegrityViolationException e) {
            String cause = String.valueOf(e.getMostSpecificCause().getMessage());
            if (cause.contains(UNIQUE_SKU_INDEX)) throw duplicateSku();
            throw e;
        }
    }

    private static ServiceException duplicateSku() {
        return new ServiceException(ErrorCode.ALREADY_EXISTS, DUPLICATE_SKU);
    }

    private static ServiceException notFound() {
        return new ServiceException(ErrorCode.NOT_FOUND, NOT_FOUND);
    }
}
