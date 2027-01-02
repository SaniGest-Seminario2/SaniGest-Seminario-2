package com.sanigest.catalog.service;

import com.sanigest.catalog.dtos.command.CreateProductCommand;
import com.sanigest.catalog.dtos.command.CreateVariantsCommand;
import com.sanigest.catalog.dtos.command.NewVariant;
import com.sanigest.catalog.entity.Product;
import com.sanigest.catalog.entity.embeddable.UnitConversion;
import com.sanigest.catalog.enums.status.ProductStatus;
import com.sanigest.catalog.exceptions.ProductErrors;
import com.sanigest.catalog.inventory.Inventory;
import com.sanigest.catalog.mappers.AuditSnapshotMapper;
import com.sanigest.catalog.messaging.outbox.DocumentAuditOutbox;
import com.sanigest.catalog.policy.ProductPolicy;
import com.sanigest.catalog.policy.VariantPolicy;
import com.sanigest.catalog.repository.ProductRepository;
import com.sanigest.errors.utils.ImportRows;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Creates the variants of an item. Once created, each one is edited like any other product. */
@Service
public class VariantService {

    private static final String SKU_FORMAT = "%s-%02d";

    private final ProductRepository repository;
    private final ProductService products;
    private final Inventory inventory;
    private final CategoryService categories;
    private final BrandService brands;
    private final DocumentAuditOutbox auditOutbox;

    public VariantService(ProductRepository repository, ProductService products, Inventory inventory, CategoryService categories,
            BrandService brands, DocumentAuditOutbox auditOutbox) {
        this.repository = repository;
        this.products = products;
        this.inventory = inventory;
        this.categories = categories;
        this.brands = brands;
        this.auditOutbox = auditOutbox;
    }

    /**
     * All or nothing. The first time, the item becomes the parent: the caller already checked that no document of another service
     * mentions it.
     *
     * @return the parent
     */
    @Transactional
    public Product create(CreateVariantsCommand command, UUID actorId) {
        long companyId = command.companyId();
        var parent = repository.findByCompanyIdAndIdForUpdate(companyId, command.parentId()).orElseThrow(ProductErrors::notFound);
        if (parent.getVersion() != command.expectedVersion()) throw ProductErrors.versionConflict();
        VariantPolicy.checkParent(parent);
        VariantPolicy.checkAttributes(parent.getAttributes(), command.attributes());
        var existing = repository.findVariants(companyId, parent.getId());
        VariantPolicy.checkVariants(command.attributes(), existing.stream().map(VariantService::valuesOf).toList(), command.variants());
        var skus = command.variants().stream().map(NewVariant::sku).filter(Objects::nonNull)
            .map(sku -> sku.toLowerCase(Locale.ROOT)).collect(Collectors.toCollection(HashSet::new));
        VariantPolicy.checkSkus(command.variants(), skus.isEmpty() ? skus : repository.findExistingSkus(companyId, skus));

        prepareParent(parent, command, actorId);
        ImportRows.map("variants", command.variants(), variant -> {
            var combination = VariantPolicy.combine(command.attributes(), variant.values());
            String sku = variant.sku() == null ? nextSku(parent, skus) : variant.sku();
            var values = inherit(parent, command, variant, VariantPolicy.nameOf(parent.getName(), combination), sku);
            ProductPolicy.check(values);
            ProductPolicy.checkName(values.name());
            return products.createVariant(values, parent.getId(), combination, actorId);
        });
        return parent;
    }

    private void prepareParent(Product parent, CreateVariantsCommand command, UUID actorId) {
        long companyId = parent.getCompanyId();
        var category = categories.find(companyId, parent.getCategoryId());
        var brand = brands.find(companyId, parent.getBrandId());
        var before = AuditSnapshotMapper.of(parent, category, brand);
        boolean tracked = parent.isTrackInventory();
        if (!parent.hasVariants() && inventory.hasHistory(companyId, parent.getId())) throw VariantPolicy.parentInUse();
        parent.becomeParent(command.attributes());
        repository.saveAndFlush(parent);
        if (tracked) inventory.trackingStopped(companyId, parent.getId());
        auditOutbox.appendUpdated(before, AuditSnapshotMapper.of(parent, category, brand), parent, actorId);
    }

    /** What the variant does not say, it takes from the parent. Later each one changes on its own. */
    private static CreateProductCommand inherit(Product parent, CreateVariantsCommand command, NewVariant variant, String name, String sku) {
        return new CreateProductCommand(parent.getCompanyId(), parent.getType(), name, sku, parent.getCategoryId(),
            parent.getBrandId(), variant.barcode(), parent.getUnit(), parent.getDescription(),
            variant.cost() == null ? parent.getCost() : variant.cost(), variant.price() == null ? parent.getPrice() : variant.price(),
            parent.getTaxRate(), parent.isTaxExempt(), command.trackInventory(), command.tracking(), variant.initialStock(),
            command.minStock(), null, null, parent.getMainSupplierId(), ProductStatus.ACTIVE, true, true, null, null,
            parent.getUnits().stream().map(UnitConversion::withoutBarcode).toList());
    }

    /** The parent's with the first free number; {@code null}, the usual generated one, if it does not fit. */
    private String nextSku(Product parent, Set<String> taken) {
        for (int number = 1; ; number++) {
            String sku = SKU_FORMAT.formatted(parent.getSku(), number);
            if (sku.length() > CreateProductCommand.MAX_SKU) return null;
            if (!repository.existsBySku(parent.getCompanyId(), sku) && taken.add(sku.toLowerCase(Locale.ROOT))) return sku;
        }
    }

    private static List<String> valuesOf(Product variant) {
        return variant.getAttributes().stream().map(attribute -> attribute.values().getFirst()).toList();
    }
}
