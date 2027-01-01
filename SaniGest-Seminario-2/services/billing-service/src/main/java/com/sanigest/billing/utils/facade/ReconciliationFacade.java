package com.sanigest.billing.utils.facade;

import com.sanigest.authorization.client.CompanyPermissionClient;
import com.sanigest.authorization.client.CurrentUserResolver;
import com.sanigest.billing.client.InvoiceSenderClient;
import com.sanigest.billing.dtos.command.StatementRow;
import com.sanigest.billing.dtos.result.ImportResult;
import com.sanigest.billing.dtos.view.Reconciliation;
import com.sanigest.billing.dtos.view.ReconciliationPeriod;
import com.sanigest.billing.dtos.view.ReconciliationView;
import com.sanigest.billing.entity.Movement;
import com.sanigest.billing.entity.StatementLine;
import com.sanigest.billing.enums.permission.BillingPermission;
import com.sanigest.billing.exceptions.ReconciliationErrors;
import com.sanigest.billing.policy.StatementPolicy;
import com.sanigest.billing.service.ReconciliationService;
import com.sanigest.billing.utils.time.BusinessCalendar;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.errors.utils.ImportRows;
import com.sanigest.paging.PageResult;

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

    public ImportResult importAll(long companyId, UUID accountId, List<StatementRow> rows, boolean validateOnly,
            String authorization) {
        var today = calendar.today();
        var valid = ImportRows.map(rows, row -> StatementPolicy.apply(row, today));
        var actor = currentUser.resolve(authorization);
        requireManageAndPlan(companyId, authorization);
        return service.importAll(companyId, accountId, valid, actor.userId(), validateOnly);
    }

    public ReconciliationView get(ReconciliationPeriod period, Boolean onlyReconciled, int page, int size, String authorization) {
        permissions.requirePermission(period.companyId(), READ, authorization);
        boolean included = plans.includesBankReconciliation(period.companyId(), authorization);
        return new ReconciliationView(service.get(period, onlyReconciled, page, size), included);
    }

    public PageResult<Movement> pendingMovements(ReconciliationPeriod period, String text, int page, int size,
            String authorization) {
        permissions.requirePermission(period.companyId(), READ, authorization);
        return service.pendingMovements(period, text, page, size);
    }

    public Reconciliation.Line reconcile(long companyId, UUID accountId, UUID lineId, Set<UUID> movementIds,
            String authorization) {
        var author = MovementFacade.authorName(currentUser.resolve(authorization));
        requireManageAndPlan(companyId, authorization);
        return service.reconcile(companyId, accountId, lineId, movementIds, author);
    }

    public int reconcileSuggested(ReconciliationPeriod period, String authorization) {
        var author = MovementFacade.authorName(currentUser.resolve(authorization));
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
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, ReconciliationErrors.NOT_IN_PLAN);
        }
    }
}
