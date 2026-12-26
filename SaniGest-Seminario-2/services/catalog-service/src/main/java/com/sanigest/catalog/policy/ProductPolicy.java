package com.sanigest.catalog.policy;

import com.sanigest.catalog.dtos.CreateProductCommand;
import com.sanigest.catalog.entity.Product;
import com.sanigest.catalog.enums.ProductType;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.validation.ValidationErrors;

import java.math.BigDecimal;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Reglas de negocio del alta y la edición que combinan varios campos. Sin Spring ni base de datos: es código puro y
 * probado.
 * <ul>
 *   <li>La categoría es obligatoria y el precio, mayor que 0: con precio 0 el artículo se facturaría gratis.</li>
 *   <li>SKU y código de barras solo admiten los caracteres de un código (sin espacios).</li>
 *   <li>La categoría y la unidad deben corresponder al tipo.</li>
 *   <li>Un servicio no tiene código de barras ni inventario.</li>
 *   <li>Existencia inicial, mínimo, máximo y ubicación solo con control de inventario; el máximo no es menor que el
 *       mínimo.</li>
 *   <li>Con control de inventario, el stock mínimo es obligatorio: sin él no hay aviso de existencias bajas.</li>
 *   <li>En la edición, el tipo no cambia y el control de inventario no se desactiva mientras haya existencias.</li>
 * </ul>
 * Lo que no aplica se rechaza en vez de descartarlo en silencio. Acumula los errores en el formato
 * {@code campo: mensaje; ...} de las respuestas de validación.
 */
public final class ProductPolicy {

    /** Tasas de ITBIS admitidas, en %. Un exento lleva 0.00 y {@code taxExempt}. */
    public static final List<String> TAX_RATES = List.of("18.00", "16.00", "0.00");

    private static final Pattern SKU = Pattern.compile("[A-Za-z0-9._/-]+");
    private static final Pattern BARCODE = Pattern.compile("[A-Za-z0-9-]+");

    static final String REQUIRED = "Es obligatorio";
    static final String POSITIVE = "Debe ser mayor que 0";
    static final String INVALID_SKU = "Solo admite letras, números, punto, guion, guion bajo y /";
    static final String INVALID_BARCODE = "Solo admite letras, números y guiones";
    static final String TYPE_MISMATCH = "No corresponde al tipo de artículo";
    static final String ONLY_PRODUCT = "Solo aplica a productos";
    static final String ONLY_TRACKED = "Solo aplica si se controlan existencias";
    static final String MAX_BELOW_MIN = "Debe ser mayor o igual que el stock mínimo";
    static final String EXEMPT_RATE = "Un artículo exento debe tener tasa 0";
    static final String TYPE_LOCKED = "No se puede cambiar el tipo de artículo";
    static final String HAS_STOCK = "No se puede desactivar mientras haya existencias";

    private ProductPolicy() {}

    /** @throws ServiceException INVALID_ARGUMENT si incumple alguna regla */
    public static void check(CreateProductCommand command) {
        var errors = new ValidationErrors();
        if (command.category() == null) {
            errors.reject("category", REQUIRED);
        } else if (!command.category().appliesTo(command.type())) {
            errors.reject("category", TYPE_MISMATCH);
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
        if (!command.trackInventory()) {
            rejectIfPresent("initialStock", command.initialStock(), errors);
            rejectIfPresent("minStock", command.minStock(), errors);
            rejectIfPresent("maxStock", command.maxStock(), errors);
            rejectIfPresent("location", command.location(), errors);
        } else if (command.minStock() == null && command.type() == ProductType.PRODUCT) {
            errors.reject("minStock", REQUIRED);
        } else if (command.minStock() != null && command.maxStock() != null
                && command.maxStock().compareTo(command.minStock()) < 0) {
            errors.reject("maxStock", MAX_BELOW_MIN);
        }
        throwIfAny(errors);
    }

    /**
     * Reglas que dependen del artículo guardado; invocarla con la fila bloqueada.
     *
     * @throws ServiceException INVALID_ARGUMENT si incumple alguna regla
     */
    public static void checkChange(Product current, CreateProductCommand values) {
        var errors = new ValidationErrors();
        if (values.type() != current.getType()) {
            errors.reject("type", TYPE_LOCKED);
        }
        BigDecimal stock = current.getCurrentStock();
        if (!values.trackInventory() && stock != null && stock.signum() > 0) {
            errors.reject("trackInventory", HAS_STOCK);
        }
        throwIfAny(errors);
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
