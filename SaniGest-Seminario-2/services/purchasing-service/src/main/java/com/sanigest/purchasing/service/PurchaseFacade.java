package com.sanigest.purchasing.service;

import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.grpc.company.ClosedMonths;
import com.sanigest.purchasing.client.CatalogProductClient;
import com.sanigest.purchasing.client.CompanyPermissionClient;
import com.sanigest.purchasing.client.CurrentUserResolver;
import com.sanigest.purchasing.config.BusinessCalendar;
import com.sanigest.purchasing.dtos.CreatePurchaseCommand;
import com.sanigest.purchasing.dtos.PurchaseCommand;
import com.sanigest.purchasing.dtos.PurchasePage;
import com.sanigest.purchasing.dtos.PurchaseQuery;
import com.sanigest.purchasing.dtos.UpdatePurchaseCommand;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.enums.PurchaseStatus;
import com.sanigest.purchasing.enums.PurchaseType;
import com.sanigest.purchasing.enums.PurchasingPermission;
import com.sanigest.validation.ValidationErrors;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

/**
 * Orquesta los casos de uso de compras, gastos y activos: identidad del actor (User Service), autorización (Company
 * Service) y productos (Catalog Service) <b>fuera</b> de la transacción, y después delega en {@link PurchaseService}.
 * <p>
 * <b>Permisos por tipo</b>: compras y activos exigen {@code PURCHASES_*}; gastos, {@code EXPENSES_*}
 * ({@link PurchaseType}). El listado muestra solo los tipos que el usuario puede leer; cambiar el tipo de un borrador
 * exige el permiso de edición de ambos. La autorización remota no es atómica con la escritura (igual que proveedores).
 */
@Component
public class PurchaseFacade {

    static final String PRODUCT_NOT_FOUND = "El producto no existe en la empresa";
    static final String NOT_A_PRODUCT = "Debe ser un producto (no un servicio)";
    static final String PRODUCT_INACTIVE = "El producto está inactivo";
    static final String DUPLICATE_SUBMISSION = "La operación ya se está registrando; recargue el listado";
    static final String FUTURE_DATE = "documentDate: No puede ser posterior a hoy";
    static final String DENIED = "No tiene permisos para realizar esta operación";
    static final Set<String> UPDATE_PERMISSIONS =
        names(PurchasingPermission.PURCHASES_UPDATE, PurchasingPermission.EXPENSES_UPDATE);

    private final CurrentUserResolver currentUser;
    private final CompanyPermissionClient permissions;
    private final CatalogProductClient products;
    private final PurchaseService service;
    private final BusinessCalendar calendar;

    public PurchaseFacade(CurrentUserResolver currentUser, CompanyPermissionClient permissions,
            CatalogProductClient products, PurchaseService service, BusinessCalendar calendar) {
        this.currentUser = currentUser;
        this.permissions = permissions;
        this.products = products;
        this.service = service;
        this.calendar = calendar;
    }

    /**
     * Alta. Una clave de idempotencia ya usada devuelve el registro existente sin volver a consultar el catálogo ni
     * escribir. Si dos envíos con la misma clave compiten, el segundo devuelve el del primero.
     */
    public Purchase create(CreatePurchaseCommand command, String authorization) {
        var values = command.values();
        var actor = currentUser.resolve(authorization);
        var closedMonths = permissions.requirePermission(values.companyId(), values.type().createPermission().name(), authorization);
        var existing = service.findByIdempotencyKey(values.companyId(), command.idempotencyKey());
        if (existing.isPresent()) {
            return existing.get();
        }
        validateDate(values, closedMonths);
        var names = productNames(values, authorization);
        try {
            return service.create(command, names, actor.userId());
        } catch (DuplicateIdempotencyKeyException e) {
            return service.findByIdempotencyKey(values.companyId(), command.idempotencyKey())
                .orElseThrow(() -> new ServiceException(ErrorCode.ALREADY_EXISTS, DUPLICATE_SUBMISSION));
        }
    }

    /**
     * Listado de los tipos que el usuario puede leer ({@code PURCHASES_READ} y/o {@code EXPENSES_READ}), en una sola
     * consulta de permisos. Sin ninguno, o filtrando por un tipo que no puede leer, es PERMISSION_DENIED. No resuelve
     * el actor: {@code CheckPermissions} ya evalúa su membresía y la lectura no registra autoría.
     */
    public <T> PurchasePage<T> list(PurchaseQuery query, String authorization, Function<Purchase, T> mapper) {
        var visible = readableTypes(query.companyId(), authorization);
        if (query.type() != null && !visible.contains(query.type())) {
            throw denied();
        }
        return service.list(query.withVisibleTypes(visible), mapper);
    }

    /** Ficha: exige el permiso de lectura de su tipo. */
    public Purchase get(long companyId, UUID purchaseId, String authorization) {
        var visible = readableTypes(companyId, authorization);
        var purchase = service.get(companyId, purchaseId);
        if (!visible.contains(purchase.getType())) {
            throw denied();
        }
        return purchase;
    }

    /**
     * Edición de un borrador: exige el permiso de edición de su tipo actual y del nuevo (una sola consulta). Un
     * registro se rechaza antes de consultar el catálogo; {@link PurchaseService#update} lo vuelve a comprobar con la
     * fila bloqueada.
     */
    public Purchase update(UpdatePurchaseCommand command, String authorization) {
        var values = command.values();
        var grant = permissions.grant(values.companyId(), UPDATE_PERMISSIONS, authorization);
        var granted = grant.permissions();
        if (granted.isEmpty()) {
            throw denied();
        }
        var current = service.get(values.companyId(), command.purchaseId());
        if (!granted.contains(current.getType().updatePermission().name())
                || !granted.contains(values.type().updatePermission().name())) {
            throw denied();
        }
        if (current.getStatus() != PurchaseStatus.DRAFT) {
            throw PurchaseService.alreadyRegistered();
        }
        validateDate(values, grant.closedMonths());
        return service.update(command, productNames(values, authorization));
    }

    /** Un registro lleva la fecha de un comprobante ya emitido, de un mes abierto; un borrador puede guardarse con otra. */
    private void validateDate(PurchaseCommand values, ClosedMonths closedMonths) {
        if (values.status() != PurchaseStatus.REGISTERED) return;
        if (values.documentDate().isAfter(calendar.today())) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, FUTURE_DATE);
        }
        closedMonths.requireOpen("documentDate", values.documentDate());
    }

    private Set<PurchaseType> readableTypes(long companyId, String authorization) {
        var granted = permissions.grantedPermissions(companyId,
            names(PurchasingPermission.PURCHASES_READ, PurchasingPermission.EXPENSES_READ), authorization);
        var visible = EnumSet.noneOf(PurchaseType.class);
        for (PurchaseType type : PurchaseType.values()) {
            if (granted.contains(type.readPermission().name())) visible.add(type);
        }
        if (visible.isEmpty()) {
            throw denied();
        }
        return visible;
    }

    /**
     * Nombre de cada producto distinto de las líneas de una compra, comprobado en el catálogo: debe existir en la
     * empresa, ser un producto (no un servicio) y estar activo. Los errores se informan en cada línea que lo usa.
     */
    private Map<UUID, String> productNames(PurchaseCommand values, String authorization) {
        if (values.type() != PurchaseType.PURCHASE) {
            return Map.of();
        }
        var lineIndexes = new LinkedHashMap<UUID, List<Integer>>();
        for (int i = 0; i < values.lines().size(); i++) {
            lineIndexes.computeIfAbsent(values.lines().get(i).productId(), id -> new ArrayList<>()).add(i);
        }
        var names = new LinkedHashMap<UUID, String>();
        var errors = new ValidationErrors();
        lineIndexes.forEach((productId, indexes) -> {
            var product = products.find(values.companyId(), productId, authorization);
            String problem = product.isEmpty() ? PRODUCT_NOT_FOUND
                : !product.get().product() ? NOT_A_PRODUCT
                : !product.get().active() ? PRODUCT_INACTIVE
                : null;
            if (problem == null) {
                names.put(productId, product.get().name());
            } else {
                indexes.forEach(i -> errors.reject("lines[" + i + "].productId", problem));
            }
        });
        if (errors.hasErrors()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
        }
        return names;
    }

    private static Set<String> names(PurchasingPermission... permissions) {
        return Arrays.stream(permissions).map(Enum::name).collect(Collectors.toUnmodifiableSet());
    }

    static ServiceException denied() {
        return new ServiceException(ErrorCode.PERMISSION_DENIED, DENIED);
    }
}
