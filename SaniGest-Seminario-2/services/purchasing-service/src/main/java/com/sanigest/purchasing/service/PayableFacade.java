package com.sanigest.purchasing.service;

import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.purchasing.client.CompanyPermissionClient;
import com.sanigest.purchasing.client.CurrentUserResolver;
import com.sanigest.purchasing.config.BusinessCalendar;
import com.sanigest.purchasing.dtos.PayableDetail;
import com.sanigest.purchasing.dtos.PayablePage;
import com.sanigest.purchasing.dtos.PayableQuery;
import com.sanigest.purchasing.dtos.RegisterSupplierPaymentCommand;
import com.sanigest.purchasing.dtos.SupplierAgingPage;
import com.sanigest.purchasing.dtos.SupplierPaymentResult;
import com.sanigest.purchasing.dtos.WithholdingRate;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.enums.PurchaseType;
import com.sanigest.purchasing.enums.PurchasingPermission;

import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

import org.springframework.stereotype.Component;

/**
 * Orchestrates accounts payable: the actor's identity (User Service) and authorization (Company Service)
 * <b>outside</b> the transaction; then it delegates to {@link PayableService}. Mirror of billing-service's
 * {@code ReceivableFacade}.
 * <p>
 * <b>Permissions</b>: list, record and history {@code PAYABLES_READ} (OWNER, ADMIN, PURCHASING_MANAGER, ACCOUNTANT
 * and VIEWER); recording a payment {@code PAYABLES_MANAGE} (OWNER, ADMIN and ACCOUNTANT). In addition, like the
 * purchase list, each document requires the read permission of its type: {@code PURCHASES_READ} for purchases and
 * assets, {@code EXPENSES_READ} for expenses. A single call to Company Service per operation. The remote
 * authorization is not atomic with the write (same as in purchases).
 */
@Component
public class PayableFacade {

    static final String DUPLICATE_SUBMISSION = "El pago ya se está registrando; recarga la cuenta";
    static final String UNKNOWN_AUTHOR = "Usuario";
    static final String DENIED = "No tienes permisos para realizar esta operación";
    private static final String READ = PurchasingPermission.PAYABLES_READ.name();
    private static final String MANAGE = PurchasingPermission.PAYABLES_MANAGE.name();
    private static final Set<String> TYPE_PERMISSIONS = Set.of(PurchasingPermission.PURCHASES_READ.name(),
        PurchasingPermission.EXPENSES_READ.name());

    private final CurrentUserResolver currentUser;
    private final CompanyPermissionClient permissions;
    private final PayableService service;
    private final BusinessCalendar calendar;
    private final WithholdingService withholdings;

    public PayableFacade(CurrentUserResolver currentUser, CompanyPermissionClient permissions, PayableService service,
            BusinessCalendar calendar, WithholdingService withholdings) {
        this.currentUser = currentUser;
        this.permissions = permissions;
        this.service = service;
        this.calendar = calendar;
        this.withholdings = withholdings;
    }

    /** List of the types they can read. Filtering by a type they cannot read is PERMISSION_DENIED. */
    public <T> PayablePage<T> list(PayableQuery query, String authorization, Function<Purchase, T> mapper) {
        var visible = readableTypes(query.companyId(), READ, authorization);
        if (query.type() != null && !visible.contains(query.type())) {
            throw denied();
        }
        return service.list(query.withVisibleTypes(visible), mapper);
    }

    /** Aging of balances per supplier, only with the types they can read. */
    public SupplierAgingPage bySupplier(PayableQuery query, String authorization) {
        return service.bySupplier(query.withVisibleTypes(readableTypes(query.companyId(), READ, authorization)));
    }

    /** Withholding rates, the same for all companies: whoever sees their accounts payable sees them. */
    public List<WithholdingRate> withholdingRates(long companyId, String authorization) {
        grant(companyId, READ, authorization);
        return withholdings.rates();
    }

    /** Record with its history: it also requires the read permission of its type. */
    public PayableDetail get(long companyId, UUID purchaseId, String authorization) {
        var visible = readableTypes(companyId, READ, authorization);
        var detail = service.get(companyId, purchaseId, calendar.today());
        if (!visible.contains(detail.purchase().getType())) {
            throw denied();
        }
        return detail;
    }

    /**
     * Records a payment. An already used key returns the existing payment (and the document's current status)
     * without validating again. If two submissions with the same key compete, the second returns the first one's.
     */
    public SupplierPaymentResult register(RegisterSupplierPaymentCommand command, String authorization) {
        var actor = currentUser.resolve(authorization);
        var grant = grant(command.companyId(), MANAGE, authorization);
        var visible = readableTypes(grant);
        var existing = service.findByIdempotencyKey(command.companyId(), command.idempotencyKey());
        if (existing.isPresent()) {
            return existing.get();
        }
        grant.closedMonths().requireOpen("paymentDate", command.paymentDate());
        String author = actor.displayName() == null ? UNKNOWN_AUTHOR : actor.displayName();
        try {
            return service.register(command, visible, actor.userId(), author, calendar.today());
        } catch (DuplicateIdempotencyKeyException e) {
            return service.findByIdempotencyKey(command.companyId(), command.idempotencyKey())
                .orElseThrow(() -> new ServiceException(ErrorCode.ALREADY_EXISTS, DUPLICATE_SUBMISSION));
        }
    }

    /**
     * Requires {@code required} and returns the types they can read, in a single permission query. Without any
     * readable type there is nothing to show or pay: PERMISSION_DENIED.
     */
    private Set<PurchaseType> readableTypes(long companyId, String required, String authorization) {
        return readableTypes(grant(companyId, required, authorization));
    }

    private CompanyPermissionClient.Grant grant(long companyId, String required, String authorization) {
        var asked = new HashSet<>(TYPE_PERMISSIONS);
        asked.add(required);
        var grant = permissions.grant(companyId, asked, authorization);
        if (!grant.permissions().contains(required)) {
            throw denied();
        }
        return grant;
    }

    private static Set<PurchaseType> readableTypes(CompanyPermissionClient.Grant grant) {
        var visible = EnumSet.noneOf(PurchaseType.class);
        for (PurchaseType type : PurchaseType.values()) {
            if (grant.permissions().contains(type.readPermission().name())) visible.add(type);
        }
        if (visible.isEmpty()) {
            throw denied();
        }
        return visible;
    }

    static ServiceException denied() {
        return new ServiceException(ErrorCode.PERMISSION_DENIED, DENIED);
    }
}
