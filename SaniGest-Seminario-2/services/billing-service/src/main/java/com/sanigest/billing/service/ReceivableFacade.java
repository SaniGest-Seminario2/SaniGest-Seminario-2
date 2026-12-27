package com.sanigest.billing.service;

import com.sanigest.billing.client.CompanyPermissionClient;
import com.sanigest.billing.client.InvoiceSenderClient;
import com.sanigest.billing.client.CurrentUserResolver;
import com.sanigest.billing.config.BusinessCalendar;
import com.sanigest.billing.dtos.CustomerAgingPage;
import com.sanigest.billing.dtos.CustomerBalance;
import com.sanigest.billing.dtos.PaymentResult;
import com.sanigest.billing.dtos.ReceivableDetail;
import com.sanigest.billing.dtos.ReceivablePage;
import com.sanigest.billing.dtos.ReceivableQuery;
import com.sanigest.billing.dtos.RegisterPaymentCommand;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.enums.BillingPermission;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

import org.springframework.stereotype.Component;

/**
 * Orquesta cuentas por cobrar: identidad del actor (User Service) y autorización (Company Service) <b>fuera</b> de la
 * transacción; después delega en {@link ReceivableService}.
 * <p>
 * <b>Permisos</b>: listado y ficha {@code RECEIVABLES_READ}; el historial de cobros de la ficha, además
 * {@code PAYMENTS_READ} (sin él la ficha llega sin cobros, no se rechaza); registrar un cobro {@code PAYMENTS_CREATE}
 * (OWNER, ADMIN y CASHIER). La autorización remota no es atómica con la escritura (igual que en facturas).
 */
@Component
public class ReceivableFacade {

    static final String DUPLICATE_SUBMISSION = "El cobro ya se está registrando; recarga la cuenta";
    static final String UNKNOWN_AUTHOR = "Usuario";
    private static final String READ = BillingPermission.RECEIVABLES_READ.name();
    private static final String PAYMENTS_READ = BillingPermission.PAYMENTS_READ.name();
    private static final String PAYMENTS_CREATE = BillingPermission.PAYMENTS_CREATE.name();

    private final CurrentUserResolver currentUser;
    private final CompanyPermissionClient permissions;
    private final ReceivableService service;
    private final BusinessCalendar calendar;
    private final InvoiceSenderClient companies;

    public ReceivableFacade(CurrentUserResolver currentUser, CompanyPermissionClient permissions,
            ReceivableService service, BusinessCalendar calendar, InvoiceSenderClient companies) {
        this.currentUser = currentUser;
        this.permissions = permissions;
        this.service = service;
        this.calendar = calendar;
        this.companies = companies;
    }

    public <T> ReceivablePage<T> list(ReceivableQuery query, String authorization, Function<Invoice, T> mapper) {
        permissions.requirePermission(query.companyId(), READ, authorization);
        return service.list(query, mapper);
    }

    /** Antigüedad de saldos por cliente. */
    public CustomerAgingPage byCustomer(ReceivableQuery query, String authorization) {
        permissions.requirePermission(query.companyId(), READ, authorization);
        return service.byCustomer(query);
    }

    /** Saldo pendiente de varios clientes (columna del listado de clientes). */
    public List<CustomerBalance> balances(long companyId, List<UUID> customerIds, String authorization) {
        permissions.requirePermission(companyId, READ, authorization);
        return service.balances(companyId, customerIds);
    }

    /** Una sola llamada a Company Service decide la ficha y el historial. */
    public ReceivableDetail get(long companyId, UUID invoiceId, String authorization) {
        var granted = permissions.grantedPermissions(companyId, Set.of(READ, PAYMENTS_READ), authorization);
        CompanyPermissionClient.require(granted, READ);
        return service.get(companyId, invoiceId, granted.contains(PAYMENTS_READ), calendar.today());
    }

    /**
     * Registra un cobro. Una clave ya usada devuelve el cobro existente (y el estado actual de la factura) sin volver a
     * validar. Si dos envíos con la misma clave compiten, el segundo devuelve el del primero.
     */
    public PaymentResult register(RegisterPaymentCommand command, String authorization) {
        var actor = currentUser.resolve(authorization);
        var closedMonths = permissions.requirePermission(command.companyId(), PAYMENTS_CREATE, authorization);
        var existing = service.findByIdempotencyKey(command.companyId(), command.idempotencyKey());
        if (existing.isPresent()) {
            return existing.get();
        }
        closedMonths.requireOpen("paymentDate", command.paymentDate());
        String author = actor.displayName() == null ? UNKNOWN_AUTHOR : actor.displayName();
        try {
            return service.register(command, actor.userId(), author, calendar.today(),
                companies.receiptPrefix(command.companyId(), authorization));
        } catch (DuplicateIdempotencyKeyException e) {
            return service.findByIdempotencyKey(command.companyId(), command.idempotencyKey())
                .orElseThrow(() -> new ServiceException(ErrorCode.ALREADY_EXISTS, DUPLICATE_SUBMISSION));
        }
    }
}
