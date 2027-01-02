package com.sanigest.catalog.service;

import com.sanigest.catalog.dtos.command.CreateProductCommand;
import com.sanigest.catalog.dtos.command.UpdateProductCommand;
import com.sanigest.catalog.dtos.query.ProductQuery;
import com.sanigest.catalog.dtos.result.ImportResult;
import com.sanigest.catalog.dtos.summary.ProductSummary;
import com.sanigest.catalog.dtos.summary.VariantCount;
import com.sanigest.catalog.dtos.view.ProductAttribute;
import com.sanigest.catalog.entity.Product;
import com.sanigest.catalog.entity.embeddable.UnitConversion;
import com.sanigest.catalog.enums.status.ProductStatus;
import com.sanigest.catalog.enums.sort.ProductSort;
import com.sanigest.catalog.exceptions.ProductErrors;
import com.sanigest.catalog.inventory.Inventory;
import com.sanigest.catalog.inventory.StockSettings;
import com.sanigest.catalog.mappers.AuditSnapshotMapper;
import com.sanigest.catalog.messaging.outbox.DocumentAuditOutbox;
import com.sanigest.catalog.messaging.outbox.ProductCostOutbox;
import com.sanigest.catalog.policy.ProductPolicy;
import com.sanigest.catalog.policy.VariantPolicy;
import com.sanigest.catalog.repository.ProductRepository;
import com.sanigest.catalog.repository.sequence.ProductSkuCounter;
import com.sanigest.catalog.utils.facade.ProductFacade;
import com.sanigest.catalog.utils.specification.ProductSpecifications;
import com.sanigest.contract.audit.event.DocumentSnapshot;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.errors.utils.ImportRows;
import com.sanigest.paging.PageResult;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import java.util.stream.Collectors;
import java.util.stream.Stream;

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

    private static final String UNIQUE_SKU_INDEX = "uk_products_company_sku";

    private final ProductRepository repository;
    private final ProductSkuCounter skuCounter;
    private final Inventory inventory;
    private final ProductCostOutbox costs;
    private final DocumentAuditOutbox auditOutbox;
    private final CategoryService categories;
    private final BrandService brands;

    public ProductService(ProductRepository repository, ProductSkuCounter skuCounter, Inventory inventory,
            ProductCostOutbox costs, DocumentAuditOutbox auditOutbox, CategoryService categories, BrandService brands) {
        this.repository = repository;
        this.skuCounter = skuCounter;
        this.inventory = inventory;
        this.costs = costs;
        this.auditOutbox = auditOutbox;
        this.categories = categories;
        this.brands = brands;
    }

    /**
     * The prior check gives a clear message in the usual case; the unique index {@code uk_products_company_sku} is the
     * guarantee against two concurrent creations with the same SKU. The initial stock is the first movement in the
     * history.
     */
    @Transactional
    public Product create(CreateProductCommand command, UUID actorId) {
        return create(command, null, List.of(), actorId);
    }

    /** The same, as a variant of an item that {@link VariantService} has locked and checked. */
    @Transactional
    public Product createVariant(CreateProductCommand command, UUID parentId, List<ProductAttribute> combination, UUID actorId) {
        return create(command, parentId, combination, actorId);
    }

    private Product create(CreateProductCommand command, UUID parentId, List<ProductAttribute> combination, UUID actorId) {
        var category = categories.resolve(command.companyId(), command.categoryId(), command.type(), null);
        var brand = brands.resolve(command.companyId(), command.brandId(), null);
        String sku = command.sku();
        if (sku == null) {
            sku = generateSku(command);
        } else if (repository.existsBySku(command.companyId(), sku)) {
            throw ProductErrors.duplicateSku();
        }
        requireFreeBarcodes(command, command.barcodes(), null);
        var created = Product.create(command, sku, actorId);
        if (parentId != null) created.becomeVariantOf(parentId, combination);
        var product = save(created);
        if (product.isTrackInventory()) {
            inventory.productCreated(stockSettings(product), command.warehouseId(), product.getCurrentStock(), product.getCreatedAt());
        }
        costs.appendCost(product);
        auditOutbox.appendCreated(product, AuditSnapshotMapper.of(product, category, brand), actorId);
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
        ImportRows.map(rows, row -> {
            categories.resolve(companyId, row.categoryId(), row.type(), null);
            return brands.resolve(companyId, row.brandId(), null);
        });
        var skus = new HashSet<>(repository.findExistingSkus(companyId,
            rows.stream().map(CreateProductCommand::sku).filter(Objects::nonNull).map(ProductService::duplicateKey)
            .toList()));
        var names = new HashSet<>(repository.findExistingNames(companyId,
            rows.stream().filter(row -> row.sku() == null).map(row -> duplicateKey(row.name())).toList()));
        var existing = new ArrayList<Integer>();
        var added = new ArrayList<CreateProductCommand>();
        for (int i = 0; i < rows.size(); i++) {
            var row = rows.get(i);
            if (row.sku() == null ? names.add(duplicateKey(row.name())) : skus.add(duplicateKey(row.sku()))) {
                added.add(row);
            } else {
                existing.add(i);
            }
        }
        if (validateOnly) {
            checkImportedBarcodes(companyId, rows, existing);
        } else {
            // First the ones that come with a SKU: a generated one cannot take a later row's.
            added.sort(Comparator.comparing(row -> row.sku() == null));
            checkImportedBarcodes(companyId, rows, existing);
            added.forEach(row -> create(row, actorId));
        }
        return new ImportResult(added.size(), existing);
    }

    /** Before creating any: this way the error says the row of the file. */
    private void checkImportedBarcodes(long companyId, List<CreateProductCommand> rows, List<Integer> existing) {
        var barcodes = rows.stream().flatMap(row -> row.barcodes().stream()).map(ProductService::duplicateKey).collect(Collectors.toSet());
        if (barcodes.isEmpty()) return;
        var taken = new HashSet<>(repository.findTakenBarcodes(companyId, barcodes, null));
        var skipped = Set.copyOf(existing);
        var position = new AtomicInteger();
        ImportRows.map(rows, row -> {
            if (skipped.contains(position.getAndIncrement())) return row;
            ProductPolicy.checkBarcodes(row, taken);
            row.barcodes().forEach(barcode -> taken.add(duplicateKey(barcode)));
            return row;
        });
    }

    /** With the company's barcodes locked until the end of the transaction: two items saved at once do not take the same one. */
    private void requireFreeBarcodes(CreateProductCommand command, List<String> barcodes, UUID productId) {
        if (barcodes.isEmpty()) return;
        repository.lock("barcodes-" + command.companyId());
        ProductPolicy.checkBarcodes(command, repository.findTakenBarcodes(command.companyId(),
            barcodes.stream().map(ProductService::duplicateKey).toList(), productId));
    }

    private static List<String> barcodesOf(Product product) {
        return Stream.concat(Stream.of(product.getBarcode()), product.getUnits().stream().map(UnitConversion::barcode))
            .filter(Objects::nonNull).toList();
    }

    private static String duplicateKey(String value) {
        return value.toLowerCase(Locale.ROOT);
    }

    @Transactional(readOnly = true)
    public Product get(long companyId, UUID productId) {
        return repository.findByCompanyIdAndId(companyId, productId).orElseThrow(ProductErrors::notFound);
    }

    /** {@code null} if {@code product} is not a variant. */
    @Transactional(readOnly = true)
    public String findParentName(Product product) {
        return product.getParentId() == null ? null
            : repository.findName(product.getCompanyId(), product.getParentId()).orElse(null);
    }

    @Transactional(readOnly = true)
    public ProductSummary getSummary(long companyId) {
        return repository.summarize(companyId);
    }

    /**
     * Locks the row and applies optimistic concurrency with the version the client read. Saving without changes neither
     * writes nor raises the version. The immediate flush detects here a SKU recorded at the same time by another
     * transaction and leaves the new version and date in the returned entity.
     */
    @Transactional
    public Product update(UpdateProductCommand command, UUID actorId) {
        var values = command.values();
        var product = repository.findByCompanyIdAndIdForUpdate(command.companyId(), command.productId())
            .orElseThrow(ProductErrors::notFound);
        if (product.getVersion() != command.expectedVersion()) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, ProductErrors.VERSION_CONFLICT);
        }
        ProductPolicy.checkChange(product, values);
        var category = categories.resolve(command.companyId(), values.categoryId(), values.type(), product.getCategoryId());
        var brand = brands.resolve(command.companyId(), values.brandId(), product.getBrandId());
        String sku = values.sku();
        if (sku == null) {
            sku = generateSku(values);
        } else if (repository.existsBySkuInAnother(command.companyId(), sku, command.productId())) {
            throw ProductErrors.duplicateSku();
        }
        // One it already had is not checked again: there are repeated ones from before the rule.
        var barcodes = new ArrayList<>(values.barcodes());
        barcodes.removeAll(barcodesOf(product));
        requireFreeBarcodes(values, barcodes, product.getId());
        BigDecimal cost = product.getCost();
        boolean tracked = product.isTrackInventory();
        var tracking = product.getTracking();
        var before = snapshot(product);
        String name = product.getName();
        boolean deactivated = product.getStatus() == ProductStatus.ACTIVE && values.status() == ProductStatus.INACTIVE;
        product.update(values, sku);
        var saved = save(product);
        if (saved.isTrackInventory()) {
            if (tracking != saved.getTracking()) inventory.trackingChanged(saved.getId());
            inventory.settingsChanged(stockSettings(saved));
        } else if (tracked) {
            inventory.trackingStopped(saved.getCompanyId(), saved.getId());
        }
        if (cost.compareTo(saved.getCost()) != 0) costs.appendCost(saved);
        auditOutbox.appendUpdated(before, AuditSnapshotMapper.of(saved, category, brand), saved, actorId);
        if (saved.hasVariants()) updateVariants(saved, name, deactivated, actorId);
        return saved;
    }

    /** A variant follows its parent's name, unless someone gave it another one, and is deactivated with it. */
    private void updateVariants(Product parent, String formerName, boolean deactivated, UUID actorId) {
        if (!deactivated && formerName.equals(parent.getName())) return;
        for (var variant : repository.findVariants(parent.getCompanyId(), parent.getId())) {
            var before = snapshot(variant);
            boolean follows = variant.getName().equals(VariantPolicy.nameOf(formerName, variant.getAttributes()));
            variant.followParent(follows ? VariantPolicy.nameOf(parent.getName(), variant.getAttributes()) : variant.getName(), deactivated);
            ProductPolicy.checkName(variant.getName());
            var saved = save(variant);
            auditOutbox.appendUpdated(before, snapshot(saved), saved, actorId);
        }
    }

    /**
     * Page of the list, already converted within the transaction with {@code mapper}, which also receives how many variants the item has.
     * The {@code id} breaks ties in the order so that pagination is stable between pages.
     */
    @Transactional(readOnly = true)
    public <T> PageResult<T> list(ProductQuery query, BiFunction<Product, Integer, T> mapper) {
        Sort sort = query.sort() == ProductSort.CREATED_AT_DESC
            ? Sort.by(Sort.Order.desc("createdAt"), Sort.Order.asc("id"))
            : Sort.by(Sort.Order.asc("name").ignoreCase(), Sort.Order.asc("id"));
        boolean searches = !query.text().isBlank();
        var categoryIds = searches ? categories.findMatching(query.companyId(), query.text()) : Set.<UUID>of();
        var brandIds = searches ? brands.findMatching(query.companyId(), query.text()) : List.<UUID>of();
        var page = repository.findAll(ProductSpecifications.matching(query, categoryIds, brandIds),
            PageRequest.of(query.page(), query.size(), sort));
        var parents = page.getContent().stream().filter(Product::hasVariants).map(Product::getId).toList();
        var variants = parents.isEmpty() ? Map.<UUID, Long>of() : repository.countVariants(query.companyId(), parents).stream()
            .collect(Collectors.toMap(VariantCount::parentId, VariantCount::variants));
        return PageResult.of(page, product -> mapper.apply(product, variants.getOrDefault(product.getId(), 0L).intValue()));
    }

    /** What the audit log compares, with the category and the brand that the item has now. */
    private DocumentSnapshot snapshot(Product product) {
        long companyId = product.getCompanyId();
        return AuditSnapshotMapper.of(product, categories.find(companyId, product.getCategoryId()),
            brands.find(companyId, product.getBrandId()));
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
        } catch (DataIntegrityViolationException exception) {
            String cause = String.valueOf(exception.getMostSpecificCause().getMessage());
            if (cause.contains(UNIQUE_SKU_INDEX)) throw ProductErrors.duplicateSku();
            throw exception;
        }
    }
}
