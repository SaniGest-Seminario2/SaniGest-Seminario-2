package com.sanigest.purchasing.utils.facade;

import com.sanigest.authorization.client.CompanyPermissionClient;
import com.sanigest.authorization.client.CurrentUserResolver;
import com.sanigest.errors.utils.ImportRows;
import com.sanigest.paging.PageResult;
import com.sanigest.purchasing.dtos.command.CreateSupplierCommand;
import com.sanigest.purchasing.dtos.command.UpdateSupplierCommand;
import com.sanigest.purchasing.dtos.query.SupplierQuery;
import com.sanigest.purchasing.dtos.result.ImportResult;
import com.sanigest.purchasing.dtos.view.SupplierDetail;
import com.sanigest.purchasing.entity.Supplier;
import com.sanigest.purchasing.enums.permission.PurchasingPermission;
import com.sanigest.purchasing.enums.type.PurchaseType;
import com.sanigest.purchasing.exceptions.PayableErrors;
import com.sanigest.purchasing.policy.SupplierPolicy;
import com.sanigest.purchasing.service.SupplierService;

import java.math.BigDecimal;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiFunction;

import org.springframework.stereotype.Component;

/**
 * Orchestrates a use case: business rules, the actor's identity (User Service) and authorization (Company Service)
 * <b>outside</b> the transaction, and then delegates to {@link SupplierService} ({@code @Transactional}).
 * <p>
 * The remote authorization is not atomic with the write: a revocation that happens between the two does not stop this
 * creation or edit. It is acceptable for suppliers (it is not a sensitive operation), same as in customers.
 */
@Component
public class SupplierFacade {

    private final CurrentUserResolver currentUser;
    private final CompanyPermissionClient permissions;
    private final SupplierService service;

    public SupplierFacade(CurrentUserResolver currentUser, CompanyPermissionClient permissions,
            SupplierService service) {
        this.currentUser = currentUser;
        this.permissions = permissions;
        this.service = service;
    }

    public Supplier create(CreateSupplierCommand command, String authorization) {
        var normalized = SupplierPolicy.apply(command);
        var actor = currentUser.resolve(authorization);
        permissions.requirePermission(normalized.companyId(), PurchasingPermission.SUPPLIERS_CREATE.name(),
            authorization);
        return service.create(normalized, actor.userId());
    }

    /** Import: the same rules and the same permission as creation, checked once for all the rows. */
    public ImportResult importAll(long companyId, List<CreateSupplierCommand> rows, boolean validateOnly,
            String authorization) {
        var normalized = ImportRows.map(rows, SupplierPolicy::apply);
        var actor = currentUser.resolve(authorization);
        permissions.requirePermission(companyId, PurchasingPermission.SUPPLIERS_CREATE.name(), authorization);
        return service.importAll(companyId, normalized, actor.userId(), validateOnly);
    }

    /**
     * List: it requires {@code SUPPLIERS_READ}; the outstanding balance, in addition, the permissions of Cuentas por pagar (it arrives
     * {@code null} without them). A single call to Company Service decides both. It does not resolve the actor with User Service:
     * {@code CheckPermissions} already evaluates the ACTIVE membership of the JWT's user and reading records no authorship.
     */
    public <T> PageResult<T> list(SupplierQuery query, String authorization,
            BiFunction<Supplier, BigDecimal, T> mapper) {
        var visible = authorize(query.companyId(), PurchasingPermission.SUPPLIERS_READ, authorization);
        return service.list(query, visible, mapper);
    }

    /** Record: the same permissions as the list. */
    public SupplierDetail get(long companyId, UUID supplierId, String authorization) {
        var visible = authorize(companyId, PurchasingPermission.SUPPLIERS_READ, authorization);
        return new SupplierDetail(service.get(companyId, supplierId),
            service.getOutstandingBalance(companyId, supplierId, visible));
    }

    /**
     * Edit with the same rules as the creation. It does not resolve the actor: {@code CheckPermissions} already
     * evaluates their membership and the supplier only stores who recorded it.
     */
    public SupplierDetail update(UpdateSupplierCommand command, String authorization) {
        var normalized = new UpdateSupplierCommand(command.supplierId(), command.expectedVersion(),
            SupplierPolicy.apply(command.values()));
        var visible = authorize(normalized.companyId(), PurchasingPermission.SUPPLIERS_UPDATE, authorization);
        return new SupplierDetail(service.update(normalized),
            service.getOutstandingBalance(normalized.companyId(), normalized.supplierId(), visible));
    }

    /**
     * Requires {@code required} and returns the accounts payable types they can see, with the same rule as
     * {@link PayableFacade}: {@code PAYABLES_READ} plus the read permission of each type. Empty ⇒ they do not see
     * the balance.
     */
    private Set<PurchaseType> authorize(long companyId, PurchasingPermission required, String authorization) {
        String payables = PurchasingPermission.PAYABLES_READ.name();
        var asked = new HashSet<>(Set.of(required.name(), payables));
        for (PurchaseType type : PurchaseType.values()) asked.add(type.readPermission().name());
        var granted = permissions.grantedPermissions(companyId, asked, authorization);
        if (!granted.contains(required.name())) {
            throw PayableErrors.denied();
        }
        var visible = EnumSet.noneOf(PurchaseType.class);
        for (PurchaseType type : PurchaseType.values()) {
            if (granted.contains(payables) && granted.contains(type.readPermission().name())) visible.add(type);
        }
        return visible;
    }
}
