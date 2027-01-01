package com.sanigest.company.utils.facade;

import com.sanigest.company.client.CurrentUserResolver;
import com.sanigest.company.client.MemberProfileClient;
import com.sanigest.company.dtos.command.UpdateCompanySettingsCommand;
import com.sanigest.company.dtos.integration.CurrentUserIdentity;
import com.sanigest.company.dtos.integration.InvoiceSenderView;
import com.sanigest.company.dtos.integration.MemberProfile;
import com.sanigest.company.dtos.query.AuditLogQuery;
import com.sanigest.company.dtos.query.InvitationQuery;
import com.sanigest.company.dtos.query.MemberQuery;
import com.sanigest.company.dtos.result.CheckoutResult;
import com.sanigest.company.dtos.view.AuditLogEntry;
import com.sanigest.company.dtos.view.CompanyModuleView;
import com.sanigest.company.dtos.view.CompanySettingsView;
import com.sanigest.company.dtos.view.DeclinedInvitation;
import com.sanigest.company.dtos.view.EffectivePermissions;
import com.sanigest.company.dtos.view.InvitationView;
import com.sanigest.company.dtos.view.MemberView;
import com.sanigest.company.dtos.view.MembershipView;
import com.sanigest.company.dtos.view.MonthClosing;
import com.sanigest.company.dtos.view.MyCompanyView;
import com.sanigest.company.dtos.view.MyInvitationView;
import com.sanigest.company.dtos.view.OwnershipTransfer;
import com.sanigest.company.dtos.view.PermissionCheck;
import com.sanigest.company.dtos.view.SubscriptionView;
import com.sanigest.company.dtos.view.TaxFilings;
import com.sanigest.company.entity.Company;
import com.sanigest.company.entity.SubscriptionCheckout;
import com.sanigest.company.enums.permission.CompanyPermission;
import com.sanigest.company.enums.permission.CompanyRole;
import com.sanigest.company.enums.type.CompanyModule;
import com.sanigest.company.enums.type.SubscriptionPlan;
import com.sanigest.company.enums.type.TaxForm;
import com.sanigest.company.exceptions.CompanyErrors;
import com.sanigest.company.metrics.CompanyOperationMetrics;
import com.sanigest.company.service.AuditLogService;
import com.sanigest.company.service.CompanyActivityService;
import com.sanigest.company.service.CompanyModuleService;
import com.sanigest.company.service.CompanyQueryService;
import com.sanigest.company.service.CompanySettingsService;
import com.sanigest.company.service.InvitationManagementService;
import com.sanigest.company.service.MembershipManagementService;
import com.sanigest.company.service.MonthClosingService;
import com.sanigest.company.service.SubscriptionBillingService;
import com.sanigest.company.service.TaxFilingService;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.paging.PageResult;

import java.time.Duration;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Application entry point of the management operations. Same as {@link CompanyInvitationFacade}:
 * <ol>
 *   <li>it resolves the actor's identity with {@link CurrentUserResolver} (gRPC to User Service) <b>without</b> an
 *   open
 *       transaction: a user who is not ACTIVE or without a verified email is rejected here;</li>
 *   <li>it delegates to the transactional service (another bean, so that its {@code @Transactional} applies).</li>
 * </ol>
 * A deadlock or lock timeout detected by PostgreSQL is translated into a conflict the user can retry (it is never
 * retried on its own: writes are not retried automatically). It records metrics per operation without
 * high-cardinality data.
 */
@Component
public class CompanyManagementFacade {

    private static final Logger log = LoggerFactory.getLogger(CompanyManagementFacade.class);

    private final CurrentUserResolver currentUser;
    private final CompanyQueryService queries;
    private final InvitationManagementService invitations;
    private final MembershipManagementService members;
    private final CompanyOperationMetrics metrics;
    private final MemberProfileClient profiles;
    private final CompanySettingsService settings;
    private final SubscriptionBillingService subscriptions;
    private final CompanyActivityService activity;
    private final MonthClosingService monthClosing;
    private final TaxFilingService taxFilings;
    private final CompanyModuleService modules;
    private final AuditLogService auditLog;

    public CompanyManagementFacade(CurrentUserResolver currentUser, CompanyQueryService queries,
            InvitationManagementService invitations, MembershipManagementService members,
            CompanyOperationMetrics metrics, MemberProfileClient profiles, CompanySettingsService settings,
            SubscriptionBillingService subscriptions, CompanyActivityService activity, MonthClosingService monthClosing,
            TaxFilingService taxFilings, CompanyModuleService modules, AuditLogService auditLog) {
        this.auditLog = auditLog;
        this.modules = modules;
        this.subscriptions = subscriptions;
        this.activity = activity;
        this.monthClosing = monthClosing;
        this.taxFilings = taxFilings;
        this.profiles = profiles;
        this.settings = settings;
        this.currentUser = currentUser;
        this.queries = queries;
        this.invitations = invitations;
        this.members = members;
        this.metrics = metrics;
    }

    public Company getCompany(Long companyId) {
        return run("get_company", actor -> queries.getCompany(companyId, actor.userId()));
    }

    public List<MyCompanyView> listMyCompanies() {
        return run("list_my_companies", actor -> queries.listMyCompanies(actor.userId()));
    }

    public MembershipView getMyMembership(Long companyId) {
        return run("get_my_membership", actor -> queries.getMyMembership(companyId, actor.userId()));
    }

    public EffectivePermissions getMyPermissions(Long companyId) {
        var permissions = run("get_my_permissions", actor -> queries.getMyPermissions(companyId, actor.userId()));
        activity.recordUse(companyId);
        return permissions;
    }

    public PermissionCheck checkPermissions(Long companyId, List<CompanyPermission> permissions) {
        var check = run("check_permissions", actor -> queries.checkPermissions(companyId, actor.userId(), permissions));
        if (check.role() != null) {
            activity.recordUse(companyId);
        }
        return check;
    }

    public PageResult<InvitationView> listInvitations(Long companyId, InvitationQuery query) {
        return run("list_invitations", actor -> invitations.list(companyId, actor.userId(), query));
    }

    public InvitationView getInvitation(Long companyId, UUID invitationId) {
        return run("get_invitation", actor -> invitations.get(companyId, actor.userId(), invitationId));
    }

    public InvitationView revokeInvitation(Long companyId, UUID invitationId) {
        return run("revoke_invitation", actor -> invitations.revoke(companyId, actor.userId(), invitationId));
    }

    public InvitationView resendInvitation(Long companyId, UUID invitationId) {
        return run("resend_invitation", actor -> invitations.resend(companyId, actor.userId(), invitationId));
    }

    /** The JWT's email must match the profile's: the inbox depends on that email. */
    public List<MyInvitationView> listMyInvitations() {
        return run("list_my_invitations", true, invitations::listForRecipient);
    }

    /** The recipient declines their invitation; it requires the JWT's email to match the profile's. */
    public DeclinedInvitation declineInvitation(UUID invitationId) {
        return run("decline_invitation", true, actor -> invitations.decline(invitationId, actor));
    }

    /**
     * Members with name and email (User Service). Each read in Company Service authorizes {@code MEMBERS_READ} in its
     * own transaction; the calls to User Service go between them, without an open transaction, and only with already
     * authorized IDs of this company.
     * <ul>
     *   <li>Without text: page of memberships and then their profiles. If User Service is not available, the
     *       page is returned without profiles (degradation): the role and the status are still useful.</li>
     *   <li>With text: candidates by status and role → matches in User Service → page restricted to them. Here
     *       a User Service failure is propagated: without it there is no filtering.</li>
     * </ul>
     */
    public PageResult<MemberView> listMembers(Long companyId, MemberQuery query) {
        return run("list_members", actor -> query.hasText()
            ? searchMembers(companyId, actor.userId(), query)
            : listMembersWithProfiles(companyId, actor.userId(), query));
    }

    private PageResult<MemberView> listMembersWithProfiles(Long companyId, UUID actorId, MemberQuery query) {
        PageResult<MembershipView> page = members.list(companyId, actorId, query);
        return withProfiles(page, optionalProfiles(page.items().stream().map(MembershipView::userId).toList()));
    }

    /** Empty if User Service is not available: the names go along with the data, they do not condition it. */
    private Map<UUID, MemberProfile> optionalProfiles(List<UUID> userIds) {
        try {
            return profiles.find(userIds, null);
        } catch (ServiceException exception) {
            if (exception.getCode() != ErrorCode.UNAVAILABLE
                && exception.getCode() != ErrorCode.DEADLINE_EXCEEDED) throw exception;
            log.warn("Response without profiles: User Service answered {}", exception.getCode());
            return Map.of();
        }
    }

    private PageResult<MemberView> searchMembers(Long companyId, UUID actorId, MemberQuery query) {
        List<UUID> candidates = members.searchCandidates(companyId, actorId, query);
        Map<UUID, MemberProfile> matches = profiles.find(candidates, query.text());
        return withProfiles(members.list(companyId, actorId, query, matches.keySet()), matches);
    }

    private static PageResult<MemberView> withProfiles(PageResult<MembershipView> page,
            Map<UUID, MemberProfile> found) {
        return new PageResult<>(page.items().stream()
            .map(membershipView -> new MemberView(membershipView, found.get(membershipView.userId()))).toList(),
            page.page(), page.size(), page.totalElements(), page.totalPages());
    }

    public MembershipView getMember(Long companyId, UUID userId) {
        return run("get_member", actor -> members.get(companyId, actor.userId(), userId));
    }

    public MembershipView updateMemberRole(Long companyId, UUID userId, CompanyRole role) {
        return run("update_member_role", actor -> members.updateRole(companyId, actor.userId(), userId, role));
    }

    public MembershipView suspendMember(Long companyId, UUID userId) {
        return run("suspend_member", actor -> members.suspend(companyId, actor.userId(), userId));
    }

    public MembershipView reactivateMember(Long companyId, UUID userId) {
        return run("reactivate_member", actor -> members.reactivate(companyId, actor.userId(), userId));
    }

    public MembershipView removeMember(Long companyId, UUID userId) {
        return run("remove_member", actor -> members.remove(companyId, actor.userId(), userId));
    }

    public OwnershipTransfer transferOwnership(Long companyId, UUID newOwnerId) {
        return run("transfer_ownership", actor -> members.transferOwnership(companyId, actor.userId(), newOwnerId));
    }

    public CompanySettingsView getSettings(Long companyId) {
        return run("get_company_settings", actor -> settings.get(companyId, actor.userId()));
    }

    public InvoiceSenderView getInvoiceSender(Long companyId) {
        return run("get_invoice_sender", actor -> settings.invoiceSender(companyId, actor.userId()));
    }

    public CompanySettingsView updateSettings(Long companyId, UpdateCompanySettingsCommand command) {
        return run("update_company_settings", actor -> settings.update(companyId, actor.userId(), command));
    }

    public List<CompanyModuleView> listModules(Long companyId) {
        return run("list_company_modules", actor -> modules.list(companyId, actor.userId()));
    }

    public List<CompanyModuleView> updateModule(Long companyId, CompanyModule module, boolean enabled) {
        return run("update_company_module", actor -> modules.update(companyId, actor.userId(), module, enabled));
    }

    public PageResult<AuditLogEntry> listAuditLog(Long companyId, AuditLogQuery query) {
        return run("list_audit_log", actor -> withNames(auditLog.list(companyId, actor.userId(), query)));
    }

    /** User Service also knows whoever is no longer a member: what they did keeps their name. */
    private PageResult<AuditLogEntry> withNames(PageResult<AuditLogEntry> page) {
        var found = optionalProfiles(page.items().stream().flatMap(entry -> Stream.of(entry.actorUserId(), entry.targetUserId())
            .filter(Objects::nonNull)).distinct().toList());
        return new PageResult<>(page.items().stream().map(entry -> entry.withNames(nameOf(found, entry.actorUserId()),
            nameOf(found, entry.targetUserId()))).toList(), page.page(), page.size(), page.totalElements(), page.totalPages());
    }

    private static String nameOf(Map<UUID, MemberProfile> found, UUID userId) {
        var profile = userId == null ? null : found.get(userId);
        return profile == null ? null : (profile.firstName() + " " + profile.lastName()).strip();
    }

    public MonthClosing getMonthClosing(Long companyId) {
        return run("get_month_closing", actor -> withActorNames(monthClosing.get(companyId, actor.userId())));
    }

    public MonthClosing closeMonth(Long companyId, YearMonth month) {
        return run("close_month", actor -> withActorNames(monthClosing.close(companyId, actor.userId(), month)));
    }

    public MonthClosing reopenMonth(Long companyId, YearMonth month, String reason) {
        return run("reopen_month",
            actor -> withActorNames(monthClosing.reopen(companyId, actor.userId(), month, reason)));
    }

    /** Outside the close's transaction, which was already committed. */
    private MonthClosing withActorNames(MonthClosing closing) {
        var found = optionalProfiles(closing.events().stream().map(MonthClosing.Event::actorId).distinct().toList());
        return closing.withEvents(closing.events().stream().map(event -> {
            var profile = found.get(event.actorId());
            return profile == null ? event
                : event.withActorName((profile.firstName() + " " + profile.lastName()).strip());
        }).toList());
    }

    public TaxFilings getTaxFilings(Long companyId, YearMonth month) {
        return run("get_tax_filings", actor -> withActorNames(taxFilings.get(companyId, actor.userId(), month)));
    }

    public TaxFilings markTaxFiling(Long companyId, YearMonth month, TaxForm form, LocalDate filedOn) {
        return run("mark_tax_filing",
            actor -> withActorNames(taxFilings.mark(companyId, actor.userId(), month, form, filedOn)));
    }

    public TaxFilings undoTaxFiling(Long companyId, YearMonth month, TaxForm form) {
        return run("undo_tax_filing", actor -> withActorNames(taxFilings.undo(companyId, actor.userId(), month, form)));
    }

    /** {@code filings} are also events of the month: the names of both are enough. */
    private TaxFilings withActorNames(TaxFilings filings) {
        var found = optionalProfiles(Stream.concat(filings.filings().stream(), filings.events().stream())
            .map(TaxFilings.Event::actorId).distinct().toList());
        return filings.map(event -> {
            var profile = found.get(event.actorId());
            return profile == null ? event
                : event.withActorName((profile.firstName() + " " + profile.lastName()).strip());
        });
    }

    public SubscriptionView getSubscription(Long companyId) {
        return run("get_subscription", actor -> subscriptions.get(companyId, actor.userId()));
    }

    public SubscriptionCheckout startSubscriptionCheckout(Long companyId, SubscriptionPlan plan) {
        return run("start_subscription_checkout", actor -> subscriptions.startCheckout(companyId, actor.userId(), plan));
    }

    public CheckoutResult confirmSubscriptionCheckout(Long companyId, UUID checkoutId, String paymentResult) {
        return run("confirm_subscription_checkout",
            actor -> subscriptions.confirmCheckout(companyId, actor.userId(), checkoutId, paymentResult));
    }

    public SubscriptionView updateSubscriptionRenewal(Long companyId, boolean autoRenew, SubscriptionPlan plan) {
        return run("update_subscription_renewal",
            actor -> subscriptions.updateRenewal(companyId, actor.userId(), autoRenew, plan));
    }

    public void contactSupport(Long companyId, String message) {
        run("contact_support", actor -> {
            subscriptions.contactSupport(companyId, actor, message);
            return null;
        });
    }

    public void useAssistantQuestion(Long companyId) {
        run("use_assistant_question", actor -> {
            subscriptions.useAssistantQuestion(companyId, actor.userId());
            return null;
        });
    }

    public void returnAssistantQuestion(Long companyId) {
        run("return_assistant_question", actor -> {
            subscriptions.returnAssistantQuestion(companyId, actor.userId());
            return null;
        });
    }

    private <T> T run(String operation, Function<CurrentUserIdentity, T> action) {
        return run(operation, false, action);
    }

    private <T> T run(String operation, boolean requireTokenEmail, Function<CurrentUserIdentity, T> action) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("CompanyManagementFacade must not be invoked inside a transaction");
        }
        long started = System.nanoTime();
        try {
            CurrentUserIdentity actor = requireTokenEmail ? currentUser.resolveWithTokenEmail() : currentUser.resolve();
            T result = action.apply(actor);
            metrics.recordSuccess(operation, Duration.ofNanos(System.nanoTime() - started));
            return result;
        } catch (ServiceException exception) {
            metrics.recordFailure(operation, exception.getCode(), Duration.ofNanos(System.nanoTime() - started));
            throw exception;
        } catch (PessimisticLockingFailureException exception) {
            // It includes CannotAcquireLockException (PostgreSQL deadlock or lock_timeout).
            metrics.recordFailure(operation, ErrorCode.ALREADY_EXISTS, Duration.ofNanos(System.nanoTime() - started));
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, CompanyErrors.CONCURRENT_CHANGE);
        } catch (RuntimeException exception) {
            metrics.recordFailure(operation, ErrorCode.INTERNAL, Duration.ofNanos(System.nanoTime() - started));
            throw exception;
        }
    }
}
