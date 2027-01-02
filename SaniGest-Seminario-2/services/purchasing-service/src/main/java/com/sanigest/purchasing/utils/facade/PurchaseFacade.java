package com.sanigest.purchasing.utils.facade;

import com.sanigest.authorization.client.CompanyPermissionClient;
import com.sanigest.authorization.client.CurrentUserResolver;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.grpc.company.ClosedMonths;
import com.sanigest.purchasing.client.CatalogProductClient;
import com.sanigest.purchasing.dtos.command.CreatePurchaseCommand;
import com.sanigest.purchasing.dtos.command.PurchaseCommand;
import com.sanigest.purchasing.dtos.command.PurchaseLineCommand;
import com.sanigest.purchasing.dtos.command.UpdatePurchaseCommand;
import com.sanigest.purchasing.dtos.integration.CatalogProduct;
import com.sanigest.purchasing.dtos.page.PurchasePage;
import com.sanigest.purchasing.dtos.query.PurchaseQuery;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.enums.permission.PurchasingPermission;
import com.sanigest.purchasing.enums.status.PurchaseStatus;
import com.sanigest.purchasing.enums.status.ReceptionStatus;
import com.sanigest.purchasing.enums.type.PurchaseType;
import com.sanigest.purchasing.exceptions.DuplicateIdempotencyKeyException;
import com.sanigest.purchasing.exceptions.PurchaseErrors;
import com.sanigest.purchasing.policy.PurchasePolicy;
import com.sanigest.purchasing.service.PurchaseService;
import com.sanigest.purchasing.utils.time.BusinessCalendar;
import com.sanigest.validation.ValidationErrors;
import com.sanigest.validation.format.UnitQuantity;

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

    static final Set<String> UPDATE_PERMISSIONS =
        permissionNames(PurchasingPermission.PURCHASES_UPDATE, PurchasingPermission.EXPENSES_UPDATE);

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
        var lineProducts = lineProducts(values, authorization);
        var complete = new CreatePurchaseCommand(withWarehouse(withUnits(values, lineProducts), authorization), command.idempotencyKey());
        try {
            return service.create(complete, lineProducts, actor.userId());
        } catch (DuplicateIdempotencyKeyException exception) {
            return service.findByIdempotencyKey(values.companyId(), command.idempotencyKey())
                .orElseThrow(() -> new ServiceException(ErrorCode.ALREADY_EXISTS, PurchaseErrors.DUPLICATE_SUBMISSION));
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
            throw PurchaseErrors.denied();
        }
        return service.list(query.withVisibleTypes(visible), mapper);
    }

    /** Record: it requires the read permission of its type. */
    public Purchase get(long companyId, UUID purchaseId, String authorization) {
        var visible = readableTypes(companyId, authorization);
        var purchase = service.get(companyId, purchaseId);
        if (!visible.contains(purchase.getType())) {
            throw PurchaseErrors.denied();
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
        var actor = currentUser.resolve(authorization);
        var grant = permissions.requestGrant(values.companyId(), UPDATE_PERMISSIONS, authorization);
        var granted = grant.permissions();
        if (granted.isEmpty()) {
            throw PurchaseErrors.denied();
        }
        var current = service.get(values.companyId(), command.purchaseId());
        if (!granted.contains(current.getType().updatePermission().name())
                || !granted.contains(values.type().updatePermission().name())) {
            throw PurchaseErrors.denied();
        }
        if (current.getStatus() != PurchaseStatus.DRAFT) {
            throw PurchaseErrors.alreadyRegistered();
        }
        validateDate(values, grant.closedMonths());
        var lineProducts = lineProducts(values, authorization);
        return service.update(new UpdatePurchaseCommand(command.purchaseId(), command.expectedVersion(),
            withWarehouse(withUnits(values, lineProducts), authorization)), lineProducts, actor.userId());
    }

    /** A registered purchase stores its warehouse also when it is the default one, which can change. */
    private PurchaseCommand withWarehouse(PurchaseCommand values, String authorization) {
        if (values.type() != PurchaseType.PURCHASE
                || values.warehouseId() == null && values.status() != PurchaseStatus.REGISTERED) return values;
        return values.withWarehouse(products.requireWarehouse(values.companyId(), values.warehouseId(), authorization));
    }

    /** A registered document carries the date of an already issued receipt, from an open month; a draft can be saved with another one. */
    private void validateDate(PurchaseCommand values, ClosedMonths closedMonths) {
        if (values.status() != PurchaseStatus.REGISTERED) return;
        if (values.documentDate().isAfter(calendar.today())) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, PurchaseErrors.FUTURE_DATE);
        }
        closedMonths.requireOpen("documentDate", values.documentDate());
    }

    private Set<PurchaseType> readableTypes(long companyId, String authorization) {
        var granted = permissions.grantedPermissions(companyId,
            permissionNames(PurchasingPermission.PURCHASES_READ, PurchasingPermission.EXPENSES_READ), authorization);
        var visible = EnumSet.noneOf(PurchaseType.class);
        for (PurchaseType type : PurchaseType.values()) {
            if (granted.contains(type.readPermission().name())) visible.add(type);
        }
        if (visible.isEmpty()) {
            throw PurchaseErrors.denied();
        }
        return visible;
    }

    /**
     * Each distinct product in a purchase's lines, checked in the catalog: it must exist in the company,
     * be a product (not a service) and be active. The errors are reported on each line that uses it. One controlled by lot or
     * by serial number cannot be recorded as already received.
     */
    private Map<UUID, CatalogProduct> lineProducts(PurchaseCommand values, String authorization) {
        if (values.type() != PurchaseType.PURCHASE) {
            return Map.of();
        }
        var lineIndexes = new LinkedHashMap<UUID, List<Integer>>();
        for (int i = 0; i < values.lines().size(); i++) {
            lineIndexes.computeIfAbsent(values.lines().get(i).productId(), id -> new ArrayList<>()).add(i);
        }
        var found = new LinkedHashMap<UUID, CatalogProduct>();
        var needs = new TreeSet<String>();
        var errors = new ValidationErrors();
        lineIndexes.forEach((productId, indexes) -> {
            var product = products.find(values.companyId(), productId, authorization);
            String problem = product.isEmpty() ? PurchaseErrors.PRODUCT_NOT_FOUND
                : !product.get().product() ? PurchaseErrors.NOT_A_PRODUCT
                : product.get().hasVariants() ? PurchaseErrors.PRODUCT_HAS_VARIANTS
                : !product.get().active() ? PurchaseErrors.PRODUCT_INACTIVE
                : null;
            if (problem == null) {
                found.put(productId, product.get());
                if (product.get().byLot()) needs.add(PurchaseErrors.RECEPTION_NEEDS_LOTS);
                if (product.get().serialized()) needs.add(PurchaseErrors.RECEPTION_NEEDS_SERIALS);
            } else {
                indexes.forEach(index -> errors.reject("lines[" + index + "].productId", problem));
            }
        });
        // The purchase does not say the lots or the serial numbers: its receptions do.
        if (!needs.isEmpty() && values.status() == PurchaseStatus.REGISTERED && values.receptionStatus() == ReceptionStatus.COMPLETE) {
            errors.reject("receptionStatus", needs.first());
        }
        if (errors.hasErrors()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
        }
        return found;
    }

    /** The lines with how many of its product's own unit theirs holds, which is the catalog's: the purchase stores it. */
    private static PurchaseCommand withUnits(PurchaseCommand values, Map<UUID, CatalogProduct> products) {
        if (values.type() != PurchaseType.PURCHASE) return values;
        var errors = new ValidationErrors();
        var lines = new ArrayList<PurchaseLineCommand>();
        for (int i = 0; i < values.lines().size(); i++) {
            var line = values.lines().get(i);
            var product = products.get(line.productId());
            if (line.unit() == null || line.unit().equals(product.unit())) {
                lines.add(line);
                continue;
            }
            var factor = product.otherUnits().get(line.unit());
            if (factor == null) {
                errors.reject("lines[" + i + "].unit", PurchaseErrors.UNIT_NOT_PURCHASED);
            } else if (UnitQuantity.toOwnUnit(line.quantity(), factor).signum() == 0) {
                errors.reject("lines[" + i + "].quantity", PurchasePolicy.POSITIVE);
            } else {
                lines.add(line.withUnit(line.unit(), factor));
            }
        }
        if (errors.hasErrors()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
        }
        return values.withLines(lines);
    }

    private static Set<String> permissionNames(PurchasingPermission... permissions) {
        return Arrays.stream(permissions).map(Enum::name).collect(Collectors.toUnmodifiableSet());
    }
}
