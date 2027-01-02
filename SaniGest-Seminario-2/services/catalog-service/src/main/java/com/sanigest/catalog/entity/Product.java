package com.sanigest.catalog.entity;

import com.sanigest.catalog.dtos.command.CreateProductCommand;
import com.sanigest.catalog.dtos.view.ProductAttribute;
import com.sanigest.catalog.entity.embeddable.UnitConversion;
import com.sanigest.catalog.enums.status.ProductStatus;
import com.sanigest.catalog.enums.status.StockStatus;
import com.sanigest.catalog.enums.type.ProductTracking;
import com.sanigest.catalog.enums.type.ProductType;
import com.sanigest.catalog.enums.type.ProductUnit;
import com.sanigest.catalog.utils.calculator.ProductPricing;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OrderBy;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import org.hibernate.annotations.Fetch;
import org.hibernate.annotations.FetchMode;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * A company's item (product or service). It always belongs to a single {@code companyId}: every query must filter by it.
 * <p>
 * {@code currentStock} is {@code null} if it does not track stock. It is only set on creation: later it changes with the
 * inventory movements, not by editing. {@code mainSupplierId} is a Purchasing Service supplier (another database: there
 * is no foreign key). {@code createdBy} is User Service's internal UUID, never Keycloak's {@code sub}.
 */
@Entity
@Table(name = "products")
public class Product {

    @Id
    private UUID id;

    @Column(name = "company_id", nullable = false, updatable = false)
    private long companyId;

    /** Of a variant; {@code null} in the rest. */
    @Column(name = "parent_id", updatable = false)
    private UUID parentId;

    /** {@code null} in an item that is neither a parent nor a variant. */
    @JdbcTypeCode(SqlTypes.JSON)
    private List<ProductAttribute> attributes;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 20)
    private ProductType type;

    @Column(nullable = false, length = 200)
    private String name;

    @Column(nullable = false, length = 50)
    private String sku;

    /** {@code null} only in items from before it was required. */
    @Column(name = "category_id")
    private UUID categoryId;

    @Column(name = "brand_id")
    private UUID brandId;

    @Column(length = 50)
    private String barcode;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ProductUnit unit;

    /** Besides {@code unit}. They are read with the item: the list shows them and the documents need them. */
    @ElementCollection(fetch = FetchType.EAGER)
    @Fetch(FetchMode.SUBSELECT)
    @CollectionTable(name = "product_units", joinColumns = @JoinColumn(name = "product_id"))
    @OrderBy("factor, unit")
    private List<UnitConversion> units = new ArrayList<>();

    @Column(length = 1000)
    private String description;

    @Column(nullable = false, precision = 15, scale = 2)
    private BigDecimal cost;

    @Column(nullable = false, precision = 15, scale = 2)
    private BigDecimal price;

    @Column(name = "tax_rate", nullable = false, precision = 5, scale = 2)
    private BigDecimal taxRate;

    @Column(name = "tax_exempt", nullable = false)
    private Boolean taxExempt;

    @Column(name = "track_inventory", nullable = false)
    private boolean trackInventory;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private ProductTracking tracking = ProductTracking.NONE;

    @Column(name = "warranty_months")
    private Integer warrantyMonths;

    @Column(name = "current_stock", precision = 16, scale = 4)
    private BigDecimal currentStock;

    /** Part of {@code currentStock} that is between two warehouses. */
    @Column(name = "in_transit", nullable = false, insertable = false, updatable = false, precision = 16, scale = 4)
    private BigDecimal inTransit;

    /** What the stock is worth. Like the units, it is set on creation and later it changes with the movements. */
    @Column(name = "inventory_value", nullable = false, updatable = false, precision = 30, scale = 2)
    private BigDecimal inventoryValue;

    @Column(name = "average_cost", nullable = false, updatable = false, precision = 30, scale = 6)
    private BigDecimal averageCost;

    @Column(name = "min_stock", precision = 16, scale = 4)
    private BigDecimal minStock;

    @Column(name = "max_stock", precision = 16, scale = 4)
    private BigDecimal maxStock;

    @Column(length = 150)
    private String location;

    @Column(name = "main_supplier_id")
    private UUID mainSupplierId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ProductStatus status;

    @Column(name = "available_for_sale", nullable = false)
    private boolean availableForSale;

    @Column(name = "available_for_purchase", nullable = false)
    private boolean availableForPurchase;

    @Column(name = "created_by", nullable = false, updatable = false)
    private UUID createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    private long version;

    protected Product() {}

    /** Creates an item from a command already validated by {@code ProductPolicy}. {@code sku}: provided or generated. */
    public static Product create(CreateProductCommand command, String sku, UUID createdBy) {
        Objects.requireNonNull(command, "command");
        var product = new Product();
        product.id = UUID.randomUUID();
        product.companyId = command.companyId();
        product.type = Objects.requireNonNull(command.type(), "type");
        product.createdBy = Objects.requireNonNull(createdBy, "createdBy");
        product.currentStock = command.initialStock();
        product.assign(command, sku);
        boolean stocked = product.currentStock != null && product.currentStock.signum() > 0;
        product.inventoryValue = stocked ? ProductPricing.stockValue(product.currentStock, product.cost) : BigDecimal.ZERO;
        product.averageCost = stocked ? product.cost : BigDecimal.ZERO;
        return product;
    }

    /**
     * Replaces all the editable fields with values already validated by {@code ProductPolicy}. The company, the type,
     * the author and the creation date do not change. Hibernate raises the version only if some value is different.
     */
    public void update(CreateProductCommand values, String newSku) {
        if (values.companyId() != companyId || values.type() != type) {
            throw new IllegalArgumentException("An item cannot change company or type");
        }
        assign(values, newSku);
    }

    /** Call it before saving it for the first time. */
    public void becomeVariantOf(UUID parent, List<ProductAttribute> combination) {
        parentId = Objects.requireNonNull(parent, "parent");
        attributes = List.copyOf(combination);
    }

    /** From now on it stands for its variants: it is not stocked, sold or bought. {@code VariantPolicy} already checked it. */
    public void becomeParent(List<ProductAttribute> definition) {
        if (parentId != null) throw new IllegalStateException("A variant cannot have variants");
        attributes = List.copyOf(definition);
        trackInventory = false;
        tracking = ProductTracking.NONE;
        warrantyMonths = null;
        currentStock = null;
        minStock = null;
        maxStock = null;
        location = null;
        availableForSale = false;
        availableForPurchase = false;
    }

    /** What a variant takes from its parent when that one is edited. */
    public void followParent(String newName, boolean deactivated) {
        name = Objects.requireNonNull(newName, "name");
        if (deactivated) status = ProductStatus.INACTIVE;
    }

    private void assign(CreateProductCommand values, String newSku) {
        name = values.name();
        sku = Objects.requireNonNull(newSku, "sku");
        categoryId = values.categoryId();
        brandId = values.brandId();
        barcode = values.barcode();
        unit = Objects.requireNonNull(values.unit(), "unit");
        // Only if they are others: replacing the content raises the version.
        if (!Set.copyOf(units).equals(Set.copyOf(values.units()))) {
            units.clear();
            units.addAll(values.units());
        }
        description = values.description();
        cost = Objects.requireNonNull(values.cost(), "cost");
        price = Objects.requireNonNull(values.price(), "price");
        taxRate = Objects.requireNonNull(values.taxRate(), "taxRate");
        taxExempt = values.taxExempt();
        trackInventory = values.trackInventory();
        if (!trackInventory) tracking = ProductTracking.NONE;
        else if (values.tracking() != null) tracking = values.tracking();
        warrantyMonths = tracking == ProductTracking.SERIAL ? values.warrantyMonths() : null;
        // Turning tracking on starts at 0; turning it off (only without stock) leaves it with none.
        if (!trackInventory) currentStock = null;
        else if (currentStock == null) currentStock = BigDecimal.ZERO;
        minStock = values.minStock();
        maxStock = values.maxStock();
        location = values.location();
        mainSupplierId = values.mainSupplierId();
        status = Objects.requireNonNull(values.status(), "status");
        availableForSale = values.availableForSale();
        availableForPurchase = values.availableForPurchase();
    }

    /** PostgreSQL stores microseconds: truncating prevents a write's response from differing from the GET's. */
    private static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    @PrePersist
    void onCreate() {
        Instant now = now();
        createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = now();
    }

    /** {@code null} if it does not track stock. */
    public StockStatus getStockStatus() {
        return currentStock == null ? null : StockStatus.of(currentStock, minStock);
    }

    public UUID getId() { return id; }
    public long getCompanyId() { return companyId; }
    public UUID getParentId() { return parentId; }
    /** Empty in an item that is neither a parent nor a variant. */
    public List<ProductAttribute> getAttributes() { return attributes == null ? List.of() : attributes; }
    public boolean hasVariants() { return parentId == null && attributes != null; }
    public ProductType getType() { return type; }
    public String getName() { return name; }
    public String getSku() { return sku; }
    public UUID getCategoryId() { return categoryId; }
    /** {@code null} without a brand. */
    public UUID getBrandId() { return brandId; }
    public String getBarcode() { return barcode; }
    /** The one its stock is counted in. */
    public ProductUnit getUnit() { return unit; }
    /** The others in which it is bought or sold. */
    public List<UnitConversion> getUnits() { return List.copyOf(units); }
    public String getDescription() { return description; }
    public BigDecimal getCost() { return cost; }
    public BigDecimal getPrice() { return price; }
    public BigDecimal getTaxRate() { return taxRate; }
    public boolean isTaxExempt() { return Boolean.TRUE.equals(taxExempt); }
    public boolean isTrackInventory() { return trackInventory; }
    public ProductTracking getTracking() { return tracking; }
    /** {@code null} without a warranty. */
    public Integer getWarrantyMonths() { return warrantyMonths; }
    public BigDecimal getCurrentStock() { return currentStock; }
    /** Zero in one just created. */
    public BigDecimal getInTransit() { return inTransit == null ? BigDecimal.ZERO : inTransit; }
    public BigDecimal getInventoryValue() { return inventoryValue; }
    public BigDecimal getMinStock() { return minStock; }
    public BigDecimal getMaxStock() { return maxStock; }
    public String getLocation() { return location; }
    public UUID getMainSupplierId() { return mainSupplierId; }
    public ProductStatus getStatus() { return status; }
    public boolean isAvailableForSale() { return availableForSale; }
    public boolean isAvailableForPurchase() { return availableForPurchase; }
    public UUID getCreatedBy() { return createdBy; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public long getVersion() { return version; }

    /** No prices or costs: an accidental log must not reveal them. */
    @Override
    public String toString() {
        return "Product[id=" + id + ", companyId=" + companyId + "]";
    }
}
