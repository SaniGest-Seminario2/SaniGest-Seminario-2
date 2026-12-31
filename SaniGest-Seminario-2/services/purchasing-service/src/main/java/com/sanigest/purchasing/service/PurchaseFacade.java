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
import com.sanigest.purchasing.enums.ReceptionStatus;
import com.sanigest.validation.ValidationErrors;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

/**
 * Orchestrates the use cases of purchases, expenses and assets: the actor's identity (User Service), authorization
 * (Company Service) and products (Catalog Service) <b>outside</b> the transaction, and then delegates to
 * {@link PurchaseService}.
 * <p>
 * <b>Permissions per type</b>: purchases and assets require {@code PURCHASES_*}; expenses, {@code EXPENSES_*}
 * ({@link PurchaseType}). The list shows only the types the user can read; changing a draft's type requires the edit
 * permission of both. The remote authorization is not atomic with the write (same as suppliers).
 */
@Component
public class PurchaseFacade {

    static final String PRODUCT_NOT_FOUND = "productNotFound";
    static final String NOT_A_PRODUCT = "notAProduct";
    static final String PRODUCT_INACTIVE = "productInactive";
    static final String RECEPTION_NEEDS_LOTS = "receptionNeedsLots";
    static final String RECEPTION_NEEDS_SERIALS = "receptionNeedsSerials";
    static final String DUPLICATE_SUBMISSION = "The operation is already being recorded";
    static final String FUTURE_DATE = "documentDate: dateInFuture";
    static final String DENIED = "No permission for this operation";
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
     * Creation. An already used idempotency key returns the existing document without querying the catalog again or
     * writing. If two submissions with the same key compete, the second returns the first one's.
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
        var complete = new CreatePurchaseCommand(withWarehouse(values, authorization), command.idempotencyKey());
        try {
            return service.create(complete, names, actor.userId());
        } catch (DuplicateIdempotencyKeyException e) {
            return service.findByIdempotencyKey(values.companyId(), command.idempotencyKey())
                .orElseThrow(() -> new ServiceException(ErrorCode.ALREADY_EXISTS, DUPLICATE_SUBMISSION));
        }
    }

    /**
     * List of the types the user can read ({@code PURCHASES_READ} and/or {@code EXPENSES_READ}), in a single
     * permission query. Without any, or filtering by a type they cannot read, it is PERMISSION_DENIED. It does not
     * resolve the actor: {@code CheckPermissions} already evaluates their membership and reading records no
     * authorship.
     */
    public <T> PurchasePage<T> list(PurchaseQuery query, String authorization, Function<Purchase, T> mapper) {
        var visible = readableTypes(query.companyId(), authorization);
        if (query.type() != null && !visible.contains(query.type())) {
            throw denied();
        }
        return service.list(query.withVisibleTypes(visible), mapper);
    }

    /** Record: it requires the read permission of its type. */
    public Purchase get(long companyId, UUID purchaseId, String authorization) {
        var visible = readableTypes(companyId, authorization);
        var purchase = service.get(companyId, purchaseId);
        if (!visible.contains(purchase.getType())) {
            throw denied();
        }
        return purchase;
    }

    /**
     * Edit of a draft: it requires the edit permission of its current type and of the new one (a single query). A
     * registered document is rejected before querying the catalog; {@link PurchaseService#update} checks it again
     * with the row locked.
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
        var names = productNames(values, authorization);
        return service.update(new UpdatePurchaseCommand(command.purchaseId(), command.expectedVersion(),
            withWarehouse(values, authorization)), names);
    }

    /** A registered purchase stores its warehouse also when it is the default one, which can change. */
    private PurchaseCommand withWarehouse(PurchaseCommand values, String authorization) {
        if (values.type() != PurchaseType.PURCHASE
                || values.warehouseId() == null && values.status() != PurchaseStatus.REGISTERED) return values;
        return values.withWarehouse(products.warehouse(values.companyId(), values.warehouseId(), authorization));
    }

    /** A registered document carries the date of an already issued receipt, from an open month; a draft can be saved with another one. */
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
     * Name of each distinct product in a purchase's lines, checked in the catalog: it must exist in the company,
     * be a product (not a service) and be active. The errors are reported on each line that uses it. One controlled by lot or
     * by serial number cannot be recorded as already received.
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
        var needs = new TreeSet<String>();
        var errors = new ValidationErrors();
        lineIndexes.forEach((productId, indexes) -> {
            var product = products.find(values.companyId(), productId, authorization);
            String problem = product.isEmpty() ? PRODUCT_NOT_FOUND
                : !product.get().product() ? NOT_A_PRODUCT
                : !product.get().active() ? PRODUCT_INACTIVE
                : null;
            if (problem == null) {
                names.put(productId, product.get().name());
                if (product.get().byLot()) needs.add(RECEPTION_NEEDS_LOTS);
                if (product.get().serialized()) needs.add(RECEPTION_NEEDS_SERIALS);
            } else {
                indexes.forEach(i -> errors.reject("lines[" + i + "].productId", problem));
            }
        });
        // The purchase does not say the lots or the serial numbers: its receptions do.
        if (!needs.isEmpty() && values.status() == PurchaseStatus.REGISTERED && values.receptionStatus() == ReceptionStatus.COMPLETE) {
            errors.reject("receptionStatus", needs.first());
        }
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
