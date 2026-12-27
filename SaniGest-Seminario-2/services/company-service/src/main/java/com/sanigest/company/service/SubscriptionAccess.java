package com.sanigest.company.service;

import com.sanigest.company.entity.CompanySubscription;
import com.sanigest.company.enums.CompanyRole;
import com.sanigest.company.enums.InvitationStatus;
import com.sanigest.company.enums.MembershipStatus;
import com.sanigest.company.enums.SubscriptionPlan;
import com.sanigest.company.payment.PaymentGateway;
import com.sanigest.company.repository.CompanyInvitationRepository;
import com.sanigest.company.repository.CompanyMembershipRepository;
import com.sanigest.company.repository.CompanyRepository;
import com.sanigest.company.repository.CompanySubscriptionRepository;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.time.Clock;
import java.util.Optional;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Lo que la suscripción permite a la empresa. Sin pasarela configurada no se aplica nada: no se bloquea a quien no tiene
 * cómo pagar; solo una suspensión de SaniGest vale siempre. Una empresa sin fila (anterior a las suscripciones y aún sin su prueba inicial) tampoco tiene límites.
 */
@Component
public class SubscriptionAccess {

    private static final String FULL = "El plan de la empresa incluye hasta %d usuarios activos y ya están ocupados";

    private final CompanySubscriptionRepository subscriptions;
    private final CompanyRepository companies;
    private final CompanyMembershipRepository memberships;
    private final CompanyInvitationRepository invitations;
    private final boolean enforced;
    private final Clock clock;

    public SubscriptionAccess(CompanySubscriptionRepository subscriptions, CompanyRepository companies,
            CompanyMembershipRepository memberships, CompanyInvitationRepository invitations,
            ObjectProvider<PaymentGateway> gateway, Clock clock) {
        this.subscriptions = subscriptions;
        this.companies = companies;
        this.memberships = memberships;
        this.invitations = invitations;
        this.enforced = gateway.getIfAvailable() != null;
        this.clock = clock;
    }

    public boolean isReadOnly(Long companyId) {
        return subscriptions.findById(companyId).filter(s -> enforced || s.isSuspended())
            .map(s -> s.status(clock.instant()).blocksWrites()).orElse(false);
    }

    /** Plan cuyos límites se aplican; {@code null} = sin límites. */
    public SubscriptionPlan planOf(Long companyId) {
        return enforcedOn(companyId).map(CompanySubscription::getPlan).orElse(null);
    }

    public boolean paymentsAvailable() {
        return enforced;
    }

    /** Miembros activos que ocupan plaza, incluido el propietario. No cuentan los suspendidos ni un contador. */
    public long activeUsers(Long companyId) {
        return seats(companyId, false).taken();
    }

    /** El primer contador de la empresa no ocupa plaza: suele ser externo y llevar varias empresas. */
    private record Seats(long users, long accountants) {

        long taken() {
            return users - Math.min(1, accountants);
        }

        Seats with(CompanyRole role) {
            return new Seats(users + 1, accountants + (role == CompanyRole.ACCOUNTANT ? 1 : 0));
        }
    }

    /**
     * Exige una plaza libre antes de invitar: las invitaciones vigentes también cuentan, para no prometer un acceso que
     * después no cabría. Quien ya está dentro nunca se expulsa, aunque la empresa baje de plan.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireSeatToInvite(Long companyId, CompanyRole role) {
        requireSeat(companyId, role, true, "Su plan incluye hasta %d usuarios, contando las invitaciones pendientes. "
            + "Amplíe el plan, suspenda a alguien o revoque una invitación");
    }

    /** Exige una plaza libre para activar a un miembro que ya se invitó o que estaba suspendido. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireSeatToActivate(Long companyId, CompanyRole role) {
        requireSeat(companyId, role, false, FULL);
    }

    /** Un contador que pasa a otro rol empieza a ocupar plaza si era el que no contaba. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireSeatToChangeRole(Long companyId, CompanyRole from, CompanyRole to) {
        if (from != CompanyRole.ACCOUNTANT || to == CompanyRole.ACCOUNTANT) return;
        var plan = planOf(companyId);
        if (plan == null) return;
        companies.findByIdForUpdate(companyId);
        var now = seats(companyId, false);
        requireFits(now, new Seats(now.users(), now.accountants() - 1), plan, FULL);
    }

    private void requireSeat(Long companyId, CompanyRole role, boolean countInvitations, String message) {
        var plan = planOf(companyId);
        if (plan == null) {
            return;
        }
        // Dos altas simultáneas no pueden ocupar la misma plaza.
        companies.findByIdForUpdate(companyId);
        var now = seats(companyId, countInvitations);
        requireFits(now, now.with(role), plan, message);
    }

    private Seats seats(Long companyId, boolean countInvitations) {
        long users = memberships.countByCompanyIdAndStatus(companyId, MembershipStatus.ACTIVE);
        long accountants = memberships.countByCompanyIdAndStatusAndRole(companyId, MembershipStatus.ACTIVE,
            CompanyRole.ACCOUNTANT);
        if (countInvitations) {
            var now = clock.instant();
            users += invitations.countByCompanyIdAndStatusAndExpiresAtAfter(companyId, InvitationStatus.PENDING, now);
            accountants += invitations.countByCompanyIdAndStatusAndRoleAndExpiresAtAfter(companyId,
                InvitationStatus.PENDING, CompanyRole.ACCOUNTANT, now);
        }
        return new Seats(users, accountants);
    }

    /** Lo que no ocupa una plaza más se permite aunque la empresa ya supere su plan (bajó de Pro a Básico). */
    private static void requireFits(Seats before, Seats after, SubscriptionPlan plan, String message) {
        if (after.taken() > before.taken() && after.taken() > plan.maxUsers()) {
            throw new ServiceException(ErrorCode.RESOURCE_EXHAUSTED, message.formatted(plan.maxUsers()));
        }
    }

    private Optional<CompanySubscription> enforcedOn(Long companyId) {
        return enforced ? subscriptions.findById(companyId) : Optional.empty();
    }
}
