package com.sanigest.company.service;

import com.sanigest.company.dtos.CompanySettingsView;
import com.sanigest.company.dtos.InvoiceSenderView;
import com.sanigest.company.dtos.DeclinedInvitation;
import com.sanigest.company.dtos.MonthClosing;
import com.sanigest.company.dtos.TaxFilings;
import com.sanigest.company.enums.TaxForm;
import com.sanigest.company.dtos.UpdateCompanySettingsCommand;

import com.sanigest.company.client.CurrentUserResolver;
import com.sanigest.company.client.MemberProfileClient;
import com.sanigest.company.dtos.MemberProfile;
import com.sanigest.company.dtos.MemberView;
import com.sanigest.company.dtos.CurrentUserIdentity;
import com.sanigest.company.dtos.EffectivePermissions;
import com.sanigest.company.dtos.InvitationQuery;
import com.sanigest.company.dtos.InvitationView;
import com.sanigest.company.dtos.MemberQuery;
import com.sanigest.company.dtos.MembershipView;
import com.sanigest.company.dtos.MyCompanyView;
import com.sanigest.company.dtos.MyInvitationView;
import com.sanigest.company.dtos.OwnershipTransfer;
import com.sanigest.company.dtos.PageResult;
import com.sanigest.company.dtos.PermissionCheck;
import com.sanigest.company.entity.Company;
import com.sanigest.company.enums.CompanyPermission;
import com.sanigest.company.dtos.CheckoutResult;
import com.sanigest.company.dtos.SubscriptionView;
import com.sanigest.company.entity.SubscriptionCheckout;
import com.sanigest.company.enums.CompanyRole;
import com.sanigest.company.enums.SubscriptionPlan;
import com.sanigest.company.metrics.CompanyOperationMetrics;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.time.Duration;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Punto de entrada de aplicación de las operaciones de gestión. Igual que {@link CompanyInvitationFacade}:
 * <ol>
 *   <li>resuelve la identidad del actor con {@link CurrentUserResolver} (gRPC a User Service) <b>sin</b> transacción
 *       abierta: un usuario no ACTIVE o sin correo verificado se rechaza aquí;</li>
 *   <li>delega en el servicio transaccional (otro bean, para que su {@code @Transactional} aplique).</li>
 * </ol>
 * Un interbloqueo o tiempo de espera de bloqueo detectado por PostgreSQL se traduce a un conflicto reintentable por
 * el usuario (nunca se reintenta solo: las escrituras no se reintentan automáticamente). Registra métricas por
 * operación sin datos de alta cardinalidad.
 */
@Component
public class CompanyManagementFacade {

    private static final Logger log = LoggerFactory.getLogger(CompanyManagementFacade.class);

    static final String CONCURRENT_CHANGE = "La operación coincidió con otro cambio; inténtalo de nuevo";

    private final CurrentUserResolver currentUser;
    private final CompanyQueryService queries;
    private final InvitationManagementService invitations;
    private final MembershipManagementService members;
    private final CompanyOperationMetrics metrics;
    private final MemberProfileClient profiles;
    private final CompanySettingsService settings;
    private final SubscriptionBilling subscriptions;
    private final CompanyActivity activity;
    private final MonthClosingService monthClosing;
    private final TaxFilingService taxFilings;

    public CompanyManagementFacade(CurrentUserResolver currentUser, CompanyQueryService queries,
            InvitationManagementService invitations, MembershipManagementService members,
            CompanyOperationMetrics metrics, MemberProfileClient profiles, CompanySettingsService settings,
            SubscriptionBilling subscriptions, CompanyActivity activity, MonthClosingService monthClosing,
            TaxFilingService taxFilings) {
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
        activity.used(companyId);
        return permissions;
    }

    public PermissionCheck checkPermissions(Long companyId, List<CompanyPermission> permissions) {
        var check = run("check_permissions", actor -> queries.checkPermissions(companyId, actor.userId(), permissions));
        if (check.role() != null) {
            activity.used(companyId);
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

    /** El correo del JWT debe coincidir con el del perfil: la bandeja depende de ese correo. */
    public List<MyInvitationView> listMyInvitations() {
        return run("list_my_invitations", true, invitations::listForRecipient);
    }

    /** El destinatario rechaza su invitación; exige que el correo del JWT coincida con el del perfil. */
    public DeclinedInvitation declineInvitation(UUID invitationId) {
        return run("decline_invitation", true, actor -> invitations.decline(invitationId, actor));
    }

    /**
     * Miembros con nombre y correo (User Service). Cada lectura en Company Service autoriza {@code MEMBERS_READ} en
     * su propia transacción; las llamadas a User Service van entre ellas, sin transacción abierta, y solo con IDs de
     * esta empresa ya autorizados.
     * <ul>
     *   <li>Sin texto: página de membresías y luego sus perfiles. Si User Service no está disponible, se devuelve la
     *       página sin perfiles (degradación): el rol y el estado siguen siendo útiles.</li>
     *   <li>Con texto: candidatos por estado y rol → coincidencias en User Service → página restringida a ellas. Aquí
     *       un fallo de User Service sí se propaga: sin él no se puede filtrar.</li>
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

    /** Vacío si User Service no está disponible: los nombres acompañan al dato, no lo condicionan. */
    private Map<UUID, MemberProfile> optionalProfiles(List<UUID> userIds) {
        try {
            return profiles.find(userIds, null);
        } catch (ServiceException e) {
            if (e.getCode() != ErrorCode.UNAVAILABLE && e.getCode() != ErrorCode.DEADLINE_EXCEEDED) throw e;
            log.warn("Respuesta sin perfiles: User Service respondió {}", e.getCode());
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
        return new PageResult<>(page.items().stream().map(m -> new MemberView(m, found.get(m.userId()))).toList(),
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

    /** Fuera de la transacción del cierre, que ya se confirmó. */
    private MonthClosing withActorNames(MonthClosing closing) {
        var found = optionalProfiles(closing.events().stream().map(MonthClosing.Event::actorId).distinct().toList());
        return closing.withEvents(closing.events().stream().map(e -> {
            var profile = found.get(e.actorId());
            return profile == null ? e : e.withActorName((profile.firstName() + " " + profile.lastName()).strip());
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

    /** {@code filings} son también eventos del mes: basta con los nombres de ambos. */
    private TaxFilings withActorNames(TaxFilings filings) {
        var found = optionalProfiles(Stream.concat(filings.filings().stream(), filings.events().stream())
            .map(TaxFilings.Event::actorId).distinct().toList());
        return filings.map(e -> {
            var profile = found.get(e.actorId());
            return profile == null ? e : e.withActorName((profile.firstName() + " " + profile.lastName()).strip());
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
            throw new IllegalStateException("CompanyManagementFacade no debe invocarse dentro de una transacción");
        }
        long started = System.nanoTime();
        try {
            CurrentUserIdentity actor = requireTokenEmail ? currentUser.resolveWithTokenEmail() : currentUser.resolve();
            T result = action.apply(actor);
            metrics.succeeded(operation, Duration.ofNanos(System.nanoTime() - started));
            return result;
        } catch (ServiceException e) {
            metrics.failed(operation, e.getCode(), Duration.ofNanos(System.nanoTime() - started));
            throw e;
        } catch (PessimisticLockingFailureException e) {
            // Incluye CannotAcquireLockException (interbloqueo o lock_timeout de PostgreSQL).
            metrics.failed(operation, ErrorCode.ALREADY_EXISTS, Duration.ofNanos(System.nanoTime() - started));
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, CONCURRENT_CHANGE);
        } catch (RuntimeException e) {
            metrics.failed(operation, ErrorCode.INTERNAL, Duration.ofNanos(System.nanoTime() - started));
            throw e;
        }
    }
}
