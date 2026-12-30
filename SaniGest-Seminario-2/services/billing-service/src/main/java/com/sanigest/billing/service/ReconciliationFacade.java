package com.sanigest.billing.service;

import com.sanigest.billing.client.CompanyPermissionClient;
import com.sanigest.billing.client.CurrentUserResolver;
import com.sanigest.billing.client.InvoiceSenderClient;
import com.sanigest.billing.config.BusinessCalendar;
import com.sanigest.billing.dtos.ImportResult;
import com.sanigest.billing.dtos.PageResult;
import com.sanigest.billing.dtos.Reconciliation;
import com.sanigest.billing.dtos.ReconciliationPeriod;
import com.sanigest.billing.dtos.StatementRow;
import com.sanigest.billing.entity.Movement;
import com.sanigest.billing.entity.StatementLine;
import com.sanigest.billing.enums.BillingPermission;
import com.sanigest.billing.policy.StatementPolicy;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ImportRows;
import com.sanigest.errors.ServiceException;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Component;

/**
 * Authorizes the reconciliation outside the transaction. A closed month does not prevent it: reconciling changes neither
 * amounts nor balances, and it is normally done once the bank has issued the month's statement.
 */
@Component
public class ReconciliationFacade {

    static final String NOT_IN_PLAN = "plan: La conciliación bancaria está incluida en el plan Pro";
    private static final String READ = BillingPermission.FINANCE_READ.name();
    private static final String MANAGE = BillingPermission.FINANCE_MANAGE.name();

    private final CurrentUserResolver currentUser;
    private final CompanyPermissionClient permissions;
    private final InvoiceSenderClient plans;
    private final ReconciliationService service;
    private final BusinessCalendar calendar;

    public ReconciliationFacade(CurrentUserResolver currentUser, CompanyPermissionClient permissions,
            InvoiceSenderClient plans, ReconciliationService service, BusinessCalendar calendar) {
        this.currentUser = currentUser;
        this.permissions = permissions;
        this.plans = plans;
        this.service = service;
        this.calendar = calendar;
    }

    /** @param included whether the plan allows importing and reconciling; what is already reconciled can always be queried */
    public record View(Reconciliation reconciliation, boolean included) {}

    public ImportResult importAll(long companyId, UUID accountId, List<StatementRow> rows, boolean validateOnly,
            String authorization) {
        var today = calendar.today();
        var valid = ImportRows.map(rows, row -> StatementPolicy.apply(row, today));
        var actor = currentUser.resolve(authorization);
        requireManageAndPlan(companyId, authorization);
        return service.importAll(companyId, accountId, valid, actor.userId(), validateOnly);
    }

    public View get(ReconciliationPeriod period, Boolean onlyReconciled, int page, int size, String authorization) {
        permissions.requirePermission(period.companyId(), READ, authorization);
        boolean included = plans.includesBankReconciliation(period.companyId(), authorization);
        return new View(service.get(period, onlyReconciled, page, size), included);
    }

    public PageResult<Movement> pendingMovements(ReconciliationPeriod period, String text, int page, int size,
            String authorization) {
        permissions.requirePermission(period.companyId(), READ, authorization);
        return service.pendingMovements(period, text, page, size);
    }

    public Reconciliation.Line reconcile(long companyId, UUID accountId, UUID lineId, Set<UUID> movementIds,
            String authorization) {
        var author = MovementFacade.author(currentUser.resolve(authorization));
        requireManageAndPlan(companyId, authorization);
        return service.reconcile(companyId, accountId, lineId, movementIds, author);
    }

    public int reconcileSuggested(ReconciliationPeriod period, String authorization) {
        var author = MovementFacade.author(currentUser.resolve(authorization));
        requireManageAndPlan(period.companyId(), authorization);
        return service.reconcileSuggested(period, author);
    }

    /** Undoing and deleting do not depend on the plan: whoever downgrades can correct and void reconciled movements. */
    public StatementLine undo(long companyId, UUID accountId, UUID lineId, String authorization) {
        permissions.requirePermission(companyId, MANAGE, authorization);
        return service.undo(companyId, accountId, lineId);
    }

    public int deletePending(ReconciliationPeriod period, String authorization) {
        permissions.requirePermission(period.companyId(), MANAGE, authorization);
        return service.deletePending(period);
    }

    private void requireManageAndPlan(long companyId, String authorization) {
        permissions.requirePermission(companyId, MANAGE, authorization);
        if (!plans.includesBankReconciliation(companyId, authorization)) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, NOT_IN_PLAN);
        }
    }
}
