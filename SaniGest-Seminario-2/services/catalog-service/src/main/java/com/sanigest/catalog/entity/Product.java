package com.sanigest.catalog.entity;

import com.sanigest.catalog.dtos.CreateProductCommand;
import com.sanigest.catalog.enums.ProductCategory;
import com.sanigest.catalog.enums.ProductStatus;
import com.sanigest.catalog.enums.ProductType;
import com.sanigest.catalog.enums.ProductUnit;
import com.sanigest.catalog.enums.StockStatus;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;

/**
 * Artículo (producto o servicio) de una empresa. Pertenece siempre a un único {@code companyId}: toda consulta debe
 * filtrar por él.
 * <p>
 * {@code currentStock} es {@code null} si no controla existencias. Solo se fija en el alta: después cambiará con los
 * movimientos de inventario, no con la edición. {@code mainSupplierId} es un proveedor de Purchasing Service (otra base:
 * no hay clave foránea). {@code createdBy} es el UUID interno de User Service, nunca el {@code sub} de Keycloak.
 */
@Entity
@Table(name = "products")
public class Product {

    @Id
    private UUID id;

    @Column(name = "company_id", nullable = false, updatable = false)
    private long companyId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 20)
    private ProductType type;

    @Column(nullable = false, length = 200)
    private String name;

    @Column(nullable = false, length = 50)
    private String sku;

    @Enumerated(EnumType.STRING)
    @Column(length = 40)
    private ProductCategory category;

    @Column(length = 50)
    private String barcode;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ProductUnit unit;

    @Column(length = 1000)
    private String description;

    @Column(nullable = false, precision = 15, scale = 2)
    private BigDecimal cost;

    @Column(nullable = false, precision = 15, scale = 2)
    private BigDecimal price;

    @Column(name = "tax_rate", nullable = false, precision = 5, scale = 2)
    private BigDecimal taxRate;

    /** Admite nulos solo para añadir la columna a una tabla con filas: db/products.sql las completa. */
    @Column(name = "tax_exempt")
    private Boolean taxExempt;

    @Column(name = "track_inventory", nullable = false)
    private boolean trackInventory;

    @Column(name = "current_stock", precision = 16, scale = 4)
    private BigDecimal currentStock;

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

    /** Crea un artículo a partir de un comando ya validado por {@code ProductPolicy}. {@code sku}: informado o generado. */
    public static Product create(CreateProductCommand command, String sku, UUID createdBy) {
        Objects.requireNonNull(command, "command");
        var product = new Product();
        product.id = UUID.randomUUID();
        product.companyId = command.companyId();
        product.type = Objects.requireNonNull(command.type(), "type");
        product.createdBy = Objects.requireNonNull(createdBy, "createdBy");
        product.currentStock = command.initialStock();
        product.assign(command, sku);
        return product;
    }

    /**
     * Reemplaza todos los campos editables con valores ya validados por {@code ProductPolicy}. La empresa, el tipo, el
     * autor y la fecha de alta no cambian. Hibernate sube la versión solo si algún valor es distinto.
     */
    public void update(CreateProductCommand values, String newSku) {
        if (values.companyId() != companyId || values.type() != type) {
            throw new IllegalArgumentException("Un artículo no puede cambiar de empresa ni de tipo");
        }
        assign(values, newSku);
    }

    private void assign(CreateProductCommand values, String newSku) {
        name = values.name();
        sku = Objects.requireNonNull(newSku, "sku");
        category = values.category();
        barcode = values.barcode();
        unit = Objects.requireNonNull(values.unit(), "unit");
        description = values.description();
        cost = Objects.requireNonNull(values.cost(), "cost");
        price = Objects.requireNonNull(values.price(), "price");
        taxRate = Objects.requireNonNull(values.taxRate(), "taxRate");
        taxExempt = values.taxExempt();
        trackInventory = values.trackInventory();
        // Al activar el control parte de 0; al desactivarlo (solo sin existencias) deja de haberlas.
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

    /** PostgreSQL guarda microsegundos: truncar evita que la respuesta de una escritura difiera de la del GET. */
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

    /** {@code null} si no controla existencias. */
    public StockStatus getStockStatus() {
        return currentStock == null ? null : StockStatus.of(currentStock, minStock);
    }

    public UUID getId() { return id; }
    public long getCompanyId() { return companyId; }
    public ProductType getType() { return type; }
    public String getName() { return name; }
    public String getSku() { return sku; }
    public ProductCategory getCategory() { return category; }
    public String getBarcode() { return barcode; }
    public ProductUnit getUnit() { return unit; }
    public String getDescription() { return description; }
    public BigDecimal getCost() { return cost; }
    public BigDecimal getPrice() { return price; }
    public BigDecimal getTaxRate() { return taxRate; }
    public boolean isTaxExempt() { return Boolean.TRUE.equals(taxExempt); }
    public boolean isTrackInventory() { return trackInventory; }
    public BigDecimal getCurrentStock() { return currentStock; }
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

    /** Sin precios ni costos: un log accidental no debe revelarlos. */
    @Override
    public String toString() {
        return "Product[id=" + id + ", companyId=" + companyId + "]";
    }
}
