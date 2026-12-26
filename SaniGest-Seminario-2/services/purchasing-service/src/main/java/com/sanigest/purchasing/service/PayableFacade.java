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
 * Orquesta cuentas por pagar: identidad del actor (User Service) y autorización (Company Service) <b>fuera</b> de la
 * transacción; después delega en {@link PayableService}. Espejo de {@code ReceivableFacade} de billing-service.
 * <p>
 * <b>Permisos</b>: listado, ficha e historial {@code PAYABLES_READ} (OWNER, ADMIN, PURCHASING_MANAGER, ACCOUNTANT y
 * VIEWER); registrar un pago {@code PAYABLES_MANAGE} (OWNER, ADMIN y ACCOUNTANT). Además, como el listado de compras,
 * cada registro exige el permiso de lectura de su tipo: {@code PURCHASES_READ} para compras y activos,
 * {@code EXPENSES_READ} para gastos. Una sola llamada a Company Service por operación. La autorización remota no es
 * atómica con la escritura (igual que en compras).
 */
@Component
public class PayableFacade {

    static final String DUPLICATE_SUBMISSION = "El pago ya se está registrando; recargue la cuenta";
    static final String UNKNOWN_AUTHOR = "Usuario";
    static final String DENIED = "No tiene permisos para realizar esta operación";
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

    /** Listado de los tipos que puede leer. Filtrar por un tipo que no puede leer es PERMISSION_DENIED. */
    public <T> PayablePage<T> list(PayableQuery query, String authorization, Function<Purchase, T> mapper) {
        var visible = readableTypes(query.companyId(), READ, authorization);
        if (query.type() != null && !visible.contains(query.type())) {
            throw denied();
        }
        return service.list(query.withVisibleTypes(visible), mapper);
    }

    /** Antigüedad de saldos por proveedor, solo con los tipos que puede leer. */
    public SupplierAgingPage bySupplier(PayableQuery query, String authorization) {
        return service.bySupplier(query.withVisibleTypes(readableTypes(query.companyId(), READ, authorization)));
    }

    /** Tasas de retención, iguales para todas las empresas: las ve quien ve sus cuentas por pagar. */
    public List<WithholdingRate> withholdingRates(long companyId, String authorization) {
        grant(companyId, READ, authorization);
        return withholdings.rates();
    }

    /** Ficha con su historial: exige además el permiso de lectura de su tipo. */
    public PayableDetail get(long companyId, UUID purchaseId, String authorization) {
        var visible = readableTypes(companyId, READ, authorization);
        var detail = service.get(companyId, purchaseId, calendar.today());
        if (!visible.contains(detail.purchase().getType())) {
            throw denied();
        }
        return detail;
    }

    /**
     * Registra un pago. Una clave ya usada devuelve el pago existente (y el estado actual del registro) sin volver a
     * validar. Si dos envíos con la misma clave compiten, el segundo devuelve el del primero.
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
     * Exige {@code required} y devuelve los tipos que puede leer, en una sola consulta de permisos. Sin ningún tipo
     * legible no hay nada que mostrar ni pagar: PERMISSION_DENIED.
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
