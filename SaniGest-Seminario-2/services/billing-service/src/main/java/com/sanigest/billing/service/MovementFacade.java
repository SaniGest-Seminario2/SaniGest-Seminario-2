package com.sanigest.billing.service;

import com.sanigest.billing.client.CompanyPermissionClient;
import com.sanigest.billing.client.CurrentUserResolver;
import com.sanigest.billing.config.BusinessCalendar;
import com.sanigest.billing.dtos.AccountBalance;
import com.sanigest.billing.dtos.AttachSupportCommand;
import com.sanigest.billing.dtos.CashFlow;
import com.sanigest.billing.dtos.CurrentUserIdentity;
import com.sanigest.billing.dtos.MovementPage;
import com.sanigest.billing.dtos.MovementQuery;
import com.sanigest.billing.dtos.RegisterMovementCommand;
import com.sanigest.billing.dtos.SaveMoneyAccountCommand;
import com.sanigest.billing.dtos.StartingBalanceCommand;
import com.sanigest.billing.dtos.VoidMovementCommand;
import com.sanigest.billing.entity.MoneyAccount;
import com.sanigest.billing.entity.Movement;
import com.sanigest.billing.entity.MovementSupport;
import com.sanigest.billing.enums.BillingPermission;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

import org.springframework.stereotype.Component;

/**
 * Orquesta ingresos y egresos: identidad del actor (User Service) y autorización (Company Service) <b>fuera</b> de la
 * transacción; después delega en {@link MovementService}.
 * <p>
 * <b>Permisos</b>: listado, detalle y saldos {@code FINANCE_READ} (OWNER, ADMIN, ACCOUNTANT y VIEWER); la lista de cuentas,
 * además quien factura, cobra, compra o paga, porque tiene que elegir una ({@link #ACCOUNT_READERS}); registrar,
 * anular, adjuntar y gestionar cuentas {@code FINANCE_MANAGE}, y exportar {@code REPORTS_EXPORT} (OWNER, ADMIN y ACCOUNTANT). La autorización remota no es atómica con la escritura (igual que
 * en facturas y cobros).
 */
@Component
public class MovementFacade {

    static final String DUPLICATE_SUBMISSION = "El movimiento ya se está registrando; recargue el listado";
    private static final String READ = BillingPermission.FINANCE_READ.name();
    private static final String EXPORT = BillingPermission.REPORTS_EXPORT.name();
    private static final String MANAGE = BillingPermission.FINANCE_MANAGE.name();
    /** Basta uno. */
    static final Set<String> ACCOUNT_READERS = Set.of(READ, BillingPermission.INVOICES_CREATE.name(),
        BillingPermission.PAYMENTS_CREATE.name(), BillingPermission.PURCHASES_CREATE.name(),
        BillingPermission.EXPENSES_CREATE.name(), BillingPermission.PAYABLES_MANAGE.name());

    private final CurrentUserResolver currentUser;
    private final CompanyPermissionClient permissions;
    private final MovementService service;
    private final BusinessCalendar calendar;
    private final MoneyAccountService accounts;

    public MovementFacade(CurrentUserResolver currentUser, CompanyPermissionClient permissions,
            MovementService service, BusinessCalendar calendar, MoneyAccountService accounts) {
        this.currentUser = currentUser;
        this.permissions = permissions;
        this.service = service;
        this.calendar = calendar;
        this.accounts = accounts;
    }

    public List<MoneyAccount> accounts(long companyId, String authorization) {
        permissions.requireAnyPermission(companyId, ACCOUNT_READERS, authorization);
        return accounts.list(companyId);
    }

    /** Alta sin {@code accountId}; edición con él. */
    public MoneyAccount saveAccount(SaveMoneyAccountCommand command, String authorization) {
        permissions.requirePermission(command.companyId(), MANAGE, authorization);
        return command.accountId() == null ? accounts.create(command) : accounts.update(command);
    }

    /** Exige {@code FINANCE_READ}: quien solo elige una cuenta para cobrar o pagar no ve cuánto tiene. */
    public List<AccountBalance> balances(long companyId, LocalDate from, LocalDate to, String authorization) {
        permissions.requirePermission(companyId, READ, authorization);
        return accounts.balances(companyId, from, to);
    }

    public AccountBalance startWith(StartingBalanceCommand command, String authorization) {
        var closedMonths = permissions.requirePermission(command.companyId(), MANAGE, authorization);
        // Desde esa fecha se calculan los saldos: ni la nueva ni la que reemplaza pueden caer en un mes cerrado.
        closedMonths.requireOpen("date", command.date());
        accounts.startingDate(command.companyId(), command.accountId())
            .ifPresent(current -> closedMonths.requireOpen("date", current));
        return accounts.startWith(command, calendar.today());
    }

    public <T> MovementPage<T> list(MovementQuery query, String authorization, Function<Movement, T> mapper) {
        permissions.requirePermission(query.companyId(), READ, authorization);
        return service.list(query, mapper);
    }

    public CashFlow cashFlow(long companyId, LocalDate from, LocalDate to, String authorization) {
        permissions.requirePermission(companyId, READ, authorization);
        return service.cashFlow(companyId, from, to);
    }

    public Movement get(long companyId, UUID movementId, String authorization) {
        permissions.requirePermission(companyId, READ, authorization);
        return service.get(companyId, movementId);
    }

    /**
     * Registra un movimiento manual. Una clave ya usada devuelve el movimiento existente. Si dos envíos con la misma
     * clave compiten, el segundo devuelve el del primero.
     */
    public Movement register(RegisterMovementCommand command, String authorization) {
        var actor = currentUser.resolve(authorization);
        var closedMonths = permissions.requirePermission(command.companyId(), MANAGE, authorization);
        var existing = service.findByIdempotencyKey(command.companyId(), command.idempotencyKey());
        if (existing.isPresent()) return existing.get();
        closedMonths.requireOpen("date", command.date());
        try {
            return service.register(command, actor.userId(), author(actor), calendar.today());
        } catch (DuplicateIdempotencyKeyException e) {
            return service.findByIdempotencyKey(command.companyId(), command.idempotencyKey())
                .orElseThrow(() -> new ServiceException(ErrorCode.ALREADY_EXISTS, DUPLICATE_SUBMISSION));
        }
    }

    public Movement voidMovement(VoidMovementCommand command, String authorization) {
        var actor = currentUser.resolve(authorization);
        var closedMonths = permissions.requirePermission(command.companyId(), MANAGE, authorization);
        // La fecha de un movimiento no cambia: puede leerse antes de bloquearlo.
        closedMonths.requireOpen("date", service.get(command.companyId(), command.movementId()).getDate());
        return service.voidMovement(command, actor.userId(), author(actor));
    }

    public Movement attach(AttachSupportCommand command, String authorization) {
        var actor = currentUser.resolve(authorization);
        permissions.requirePermission(command.companyId(), MANAGE, authorization);
        return service.attach(command, actor.userId(), author(actor));
    }

    public MovementSupport support(long companyId, UUID movementId, String authorization) {
        permissions.requirePermission(companyId, READ, authorization);
        return service.support(companyId, movementId);
    }

    /** Exige los dos: {@code FINANCE_READ} para ver los datos y {@code REPORTS_EXPORT} para llevárselos. */
    public <T> T export(MovementQuery query, String authorization, Function<List<Movement>, T> mapper) {
        var granted = permissions.grantedPermissions(query.companyId(), Set.of(READ, EXPORT), authorization);
        CompanyPermissionClient.require(granted, READ);
        CompanyPermissionClient.require(granted, EXPORT);
        return service.export(query, mapper);
    }

    private static String author(CurrentUserIdentity actor) {
        return actor.displayName() == null ? ReceivableFacade.UNKNOWN_AUTHOR : actor.displayName();
    }
}
