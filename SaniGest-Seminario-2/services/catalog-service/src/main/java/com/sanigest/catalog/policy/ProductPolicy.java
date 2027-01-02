package com.sanigest.catalog.policy;

import com.sanigest.catalog.dtos.command.CreateProductCommand;
import com.sanigest.catalog.entity.Product;
import com.sanigest.catalog.enums.type.ProductTracking;
import com.sanigest.catalog.enums.type.ProductType;
import com.sanigest.catalog.enums.type.ProductUnit;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.validation.ValidationErrors;

import java.math.BigDecimal;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Business rules of creation and editing that combine several fields. No Spring or database: it is pure, tested
 * code.
 * <ul>
 *   <li>The category is required and the price, greater than 0: with a price of 0 the item would be invoiced for
 *   free.</li>
 *   <li>SKU and barcode only accept the characters of a code (no spaces).</li>
 *   <li>The unit must correspond to the type. That of the category is checked by {@code CategoryService}, which reads it.</li>
 *   <li>A service has no barcode, inventory or other units.</li>
 *   <li>The other units are different from the product's own and from each other, and so are their barcodes.</li>
 *   <li>Initial stock, minimum, maximum and location only with inventory tracking; the maximum is not lower than
 *   the
 *       minimum.</li>
 *   <li>Only a product with inventory tracking is controlled by lot or by serial number, and it is created without stock: its
 *       units enter with theirs in a reception or a count. Only one with serial numbers has a warranty.</li>
 *   <li>With inventory tracking, the minimum stock is required: without it there is no low stock alert.</li>
 *   <li>An item with variants is not stocked, sold or bought: its variants are.</li>
 *   <li>When editing, the type does not change and inventory tracking is not turned off while there is stock.</li>
 * </ul>
 * What does not apply is rejected instead of silently discarded. It accumulates the errors in the
 * {@code campo: mensaje; ...} format of the validation responses.
 */
public final class ProductPolicy {

    /** Accepted ITBIS rates, in %. An exempt one carries 0.00 and {@code taxExempt}. */
    public static final List<String> TAX_RATES = List.of("18.00", "16.00", "0.00");

    private static final Pattern SKU = Pattern.compile("[A-Za-z0-9._/-]+");
    private static final Pattern BARCODE = Pattern.compile("[A-Za-z0-9-]+");

    static final String REQUIRED = "required";
    static final String POSITIVE = "greaterThan(min=0)";
    static final String INVALID_SKU = "invalidSku";
    static final String INVALID_BARCODE = "invalidBarcode";
    static final String TYPE_MISMATCH = "categoryTypeMismatch";
    static final String ONLY_PRODUCT = "onlyProducts";
    static final String ONLY_TRACKED = "onlyTracked";
    static final String LOT_INITIAL_STOCK = "lotInitialStock";
    static final String SERIAL_INITIAL_STOCK = "serialInitialStock";
    static final String ONLY_SERIALIZED = "onlySerialized";
    static final String MAX_BELOW_MIN = "maxBelowMin";
    static final String EXEMPT_RATE = "exemptItemRate";
    static final String TYPE_LOCKED = "itemTypeLocked";
    static final String UNIT_REPEATED = "unitRepeated";
    static final String BARCODE_TAKEN = "barcodeTaken";
    static final String BARCODE_REPEATED = "barcodeRepeated";
    static final String NOT_WITH_VARIANTS = "notWithVariants";
    public static final String HAS_STOCK = "itemHasStock";

    public static final String TRACKING_HAS_STOCK = "trackingHasStock";

    private ProductPolicy() {}

    /** @throws ServiceException INVALID_ARGUMENT if it breaks any rule */
    public static void check(CreateProductCommand command) {
        var errors = new ValidationErrors();
        if (command.categoryId() == null) {
            errors.reject("categoryId", REQUIRED);
        }
        if (command.price() != null && command.price().signum() == 0) {
            errors.reject("price", POSITIVE);
        }
        if (command.taxExempt() && command.taxRate() != null && command.taxRate().signum() != 0) {
            errors.reject("taxRate", EXEMPT_RATE);
        }
        if (command.sku() != null && !SKU.matcher(command.sku()).matches()) {
            errors.reject("sku", INVALID_SKU);
        }
        if (command.barcode() != null && !BARCODE.matcher(command.barcode()).matches()) {
            errors.reject("barcode", INVALID_BARCODE);
        }
        if (!command.unit().appliesTo(command.type())) {
            errors.reject("unit", TYPE_MISMATCH);
        }
        if (command.type() == ProductType.SERVICE) {
            if (command.barcode() != null) errors.reject("barcode", ONLY_PRODUCT);
            if (command.trackInventory()) errors.reject("trackInventory", ONLY_PRODUCT);
        }
        checkUnits(command, errors);
        var tracking = command.tracking();
        if (tracking == ProductTracking.LOT || tracking == ProductTracking.SERIAL) {
            if (!command.trackInventory()) errors.reject("tracking", ONLY_TRACKED);
            else if (command.initialStock() != null && command.initialStock().signum() > 0) {
                errors.reject("initialStock", tracking == ProductTracking.LOT ? LOT_INITIAL_STOCK : SERIAL_INITIAL_STOCK);
            }
        }
        // Without saying it, an edit keeps the one it has.
        if (command.warrantyMonths() != null && tracking != null && tracking != ProductTracking.SERIAL) {
            errors.reject("warrantyMonths", ONLY_SERIALIZED);
        }
        if (!command.trackInventory()) {
            rejectIfPresent("initialStock", command.initialStock(), errors);
            rejectIfPresent("minStock", command.minStock(), errors);
            rejectIfPresent("maxStock", command.maxStock(), errors);
            rejectIfPresent("location", command.location(), errors);
            rejectIfPresent("warehouseId", command.warehouseId(), errors);
        } else if (command.minStock() == null && command.type() == ProductType.PRODUCT) {
            errors.reject("minStock", REQUIRED);
        } else if (command.minStock() != null && command.maxStock() != null
                && command.maxStock().compareTo(command.minStock()) < 0) {
            errors.reject("maxStock", MAX_BELOW_MIN);
        }
        throwIfAny(errors);
    }

    private static void checkUnits(CreateProductCommand command, ValidationErrors errors) {
        if (command.type() == ProductType.SERVICE) {
            if (!command.units().isEmpty()) errors.reject("units", ONLY_PRODUCT);
            return;
        }
        var units = new HashSet<ProductUnit>();
        units.add(command.unit());
        var barcodes = new HashSet<String>();
        if (command.barcode() != null) barcodes.add(command.barcode().toLowerCase(Locale.ROOT));
        for (int i = 0; i < command.units().size(); i++) {
            var other = command.units().get(i);
            String path = "units[" + i + "].";
            if (!other.unit().appliesTo(ProductType.PRODUCT)) errors.reject(path + "unit", TYPE_MISMATCH);
            else if (!units.add(other.unit())) errors.reject(path + "unit", UNIT_REPEATED);
            if (other.factor().signum() <= 0) errors.reject(path + "factor", POSITIVE);
            if (other.barcode() == null) continue;
            if (!BARCODE.matcher(other.barcode()).matches()) errors.reject(path + "barcode", INVALID_BARCODE);
            else if (!barcodes.add(other.barcode().toLowerCase(Locale.ROOT))) errors.reject(path + "barcode", BARCODE_REPEATED);
        }
    }

    /**
     * A barcode belongs to one product of the company.
     *
     * @param taken those of {@code command} that another item has, in lowercase
     * @throws ServiceException INVALID_ARGUMENT in the field of each one
     */
    public static void checkBarcodes(CreateProductCommand command, Set<String> taken) {
        var errors = new ValidationErrors();
        if (isTaken(command.barcode(), taken)) errors.reject("barcode", BARCODE_TAKEN);
        for (int i = 0; i < command.units().size(); i++) {
            if (isTaken(command.units().get(i).barcode(), taken)) errors.reject("units[" + i + "].barcode", BARCODE_TAKEN);
        }
        throwIfAny(errors);
    }

    private static boolean isTaken(String barcode, Set<String> taken) {
        return barcode != null && taken.contains(barcode.toLowerCase(Locale.ROOT));
    }

    /**
     * Rules that depend on the stored item; call it with the row locked.
     *
     * @throws ServiceException INVALID_ARGUMENT if it breaks any rule
     */
    public static void checkChange(Product current, CreateProductCommand values) {
        var errors = new ValidationErrors();
        if (values.type() != current.getType()) {
            errors.reject("type", TYPE_LOCKED);
        }
        BigDecimal stock = current.getCurrentStock();
        if (!values.trackInventory() && stock != null && stock.signum() != 0) {
            errors.reject("trackInventory", HAS_STOCK);
        }
        if (current.hasVariants()) {
            if (values.trackInventory()) errors.reject("trackInventory", NOT_WITH_VARIANTS);
            if (values.availableForSale()) errors.reject("availableForSale", NOT_WITH_VARIANTS);
            if (values.availableForPurchase()) errors.reject("availableForPurchase", NOT_WITH_VARIANTS);
        }
        throwIfAny(errors);
    }

    /** Of a name that the service puts together. */
    public static void checkName(String name) {
        if (name.length() > CreateProductCommand.MAX_NAME) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "name: maxCharacters(max=" + CreateProductCommand.MAX_NAME + ")");
        }
    }

    private static void rejectIfPresent(String field, Object value, ValidationErrors errors) {
        if (value != null) errors.reject(field, ONLY_TRACKED);
    }

    private static void throwIfAny(ValidationErrors errors) {
        if (errors.hasErrors()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
        }
    }
}
