package com.sanigest.billing.utils.facade;

import com.sanigest.authorization.client.CompanyPermissionClient;
import com.sanigest.authorization.client.CurrentUserResolver;
import com.sanigest.authorization.dtos.CurrentUserIdentity;
import com.sanigest.billing.dtos.command.AttachSupportCommand;
import com.sanigest.billing.dtos.command.RegisterMovementCommand;
import com.sanigest.billing.dtos.command.SaveMoneyAccountCommand;
import com.sanigest.billing.dtos.command.StartingBalanceCommand;
import com.sanigest.billing.dtos.command.VoidMovementCommand;
import com.sanigest.billing.dtos.page.MovementPage;
import com.sanigest.billing.dtos.query.MovementQuery;
import com.sanigest.billing.dtos.report.CashFlow;
import com.sanigest.billing.dtos.summary.AccountBalance;
import com.sanigest.billing.entity.MoneyAccount;
import com.sanigest.billing.entity.Movement;
import com.sanigest.billing.entity.MovementSupport;
import com.sanigest.billing.enums.permission.BillingPermission;
import com.sanigest.billing.exceptions.DuplicateIdempotencyKeyException;
import com.sanigest.billing.exceptions.MovementErrors;
import com.sanigest.billing.service.MoneyAccountService;
import com.sanigest.billing.service.MovementService;
import com.sanigest.billing.utils.time.BusinessCalendar;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

import org.springframework.stereotype.Component;

/**
 * Orchestrates income and expenses: actor identity (User Service) and authorization (Company Service) <b>outside</b> the
 * transaction; then it delegates to {@link MovementService}.
 * <p>
 * <b>Permissions</b>: list, detail and balances {@code FINANCE_READ} (OWNER, ADMIN, ACCOUNTANT and VIEWER); the list of accounts,
 * also whoever invoices, collects, purchases or pays, because they have to choose one ({@link #ACCOUNT_READERS}); recording,
 * voiding, attaching and managing accounts {@code FINANCE_MANAGE}, and exporting {@code REPORTS_EXPORT} (OWNER, ADMIN and ACCOUNTANT). The remote authorization is not atomic with the write
 * (same as in invoices and collections).
 */
@Component
public class MovementFacade {

    private static final String READ = BillingPermission.FINANCE_READ.name();
    private static final String EXPORT = BillingPermission.REPORTS_EXPORT.name();
    private static final String MANAGE = BillingPermission.FINANCE_MANAGE.name();
    /** One is enough. */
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

    public List<MoneyAccount> listAccounts(long companyId, String authorization) {
        permissions.requireAnyPermission(companyId, ACCOUNT_READERS, authorization);
        return accounts.list(companyId);
    }

    /** Creation without {@code accountId}; edit with it. */
    public MoneyAccount saveAccount(SaveMoneyAccountCommand command, String authorization) {
        var actor = currentUser.resolve(authorization);
        permissions.requirePermission(command.companyId(), MANAGE, authorization);
        return command.accountId() == null ? accounts.create(command, actor.userId())
            : accounts.update(command, actor.userId());
    }

    /** It requires {@code FINANCE_READ}: whoever only chooses an account to collect or pay does not see how much it has. */
    public List<AccountBalance> listBalances(long companyId, LocalDate from, LocalDate to, String authorization) {
        permissions.requirePermission(companyId, READ, authorization);
        return accounts.calculateBalances(companyId, from, to);
    }

    public AccountBalance startWith(StartingBalanceCommand command, String authorization) {
        var actor = currentUser.resolve(authorization);
        var closedMonths = permissions.requirePermission(command.companyId(), MANAGE, authorization);
        // The balances are calculated from that date: neither the new one nor the one it replaces can fall in a closed month.
        closedMonths.requireOpen("date", command.date());
        accounts.startingDate(command.companyId(), command.accountId())
            .ifPresent(current -> closedMonths.requireOpen("date", current));
        return accounts.startWith(command, calendar.today(), actor.userId());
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
     * Records a manual movement. An already used key returns the existing movement. If two submissions with the same
     * key compete, the second one returns the first one's.
     */
    public Movement register(RegisterMovementCommand command, String authorization) {
        var actor = currentUser.resolve(authorization);
        var closedMonths = permissions.requirePermission(command.companyId(), MANAGE, authorization);
        var existing = service.findByIdempotencyKey(command.companyId(), command.idempotencyKey());
        if (existing.isPresent()) return existing.get();
        closedMonths.requireOpen("date", command.date());
        try {
            return service.register(command, actor.userId(), authorName(actor), calendar.today());
        } catch (DuplicateIdempotencyKeyException exception) {
            return service.findByIdempotencyKey(command.companyId(), command.idempotencyKey())
                .orElseThrow(() -> new ServiceException(ErrorCode.ALREADY_EXISTS, MovementErrors.DUPLICATE_SUBMISSION));
        }
    }

    public Movement voidMovement(VoidMovementCommand command, String authorization) {
        var actor = currentUser.resolve(authorization);
        var closedMonths = permissions.requirePermission(command.companyId(), MANAGE, authorization);
        // A movement's date does not change: it can be read before locking it.
        closedMonths.requireOpen("date", service.get(command.companyId(), command.movementId()).getDate());
        return service.voidMovement(command, actor.userId(), authorName(actor));
    }

    public Movement attachSupport(AttachSupportCommand command, String authorization) {
        var actor = currentUser.resolve(authorization);
        permissions.requirePermission(command.companyId(), MANAGE, authorization);
        return service.attachSupport(command, actor.userId(), authorName(actor));
    }

    public MovementSupport getSupport(long companyId, UUID movementId, String authorization) {
        permissions.requirePermission(companyId, READ, authorization);
        return service.getSupport(companyId, movementId);
    }

    /** It requires both: {@code FINANCE_READ} to see the data and {@code REPORTS_EXPORT} to take them away. */
    public <T> T export(MovementQuery query, String authorization, Function<List<Movement>, T> mapper) {
        var granted = permissions.grantedPermissions(query.companyId(), Set.of(READ, EXPORT), authorization);
        CompanyPermissionClient.require(granted, READ);
        CompanyPermissionClient.require(granted, EXPORT);
        return service.export(query, mapper);
    }

    static String authorName(CurrentUserIdentity actor) {
        return actor.displayName();
    }
}
