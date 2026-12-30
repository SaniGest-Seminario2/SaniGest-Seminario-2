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
 * What the subscription allows the company. Without a configured gateway nothing is applied: whoever has no
 * way to pay is not blocked; only a SaniGest suspension always holds. A company without a row (from before subscriptions and still without its initial trial) has
 * no limits either.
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

    /** Plan whose limits apply; {@code null} = no limits. */
    public SubscriptionPlan planOf(Long companyId) {
        return enforcedOn(companyId).map(CompanySubscription::getPlan).orElse(null);
    }

    public boolean paymentsAvailable() {
        return enforced;
    }

    /** Active members who take up a seat, including the owner. Suspended ones and one accountant do not count. */
    public long activeUsers(Long companyId) {
        return seats(companyId, false).taken();
    }

    /** The company's first accountant does not take up a seat: they are usually external and work for several companies. */
    private record Seats(long users, long accountants) {

        long taken() {
            return users - Math.min(1, accountants);
        }

        Seats with(CompanyRole role) {
            return new Seats(users + 1, accountants + (role == CompanyRole.ACCOUNTANT ? 1 : 0));
        }
    }

    /**
     * Requires a free seat before inviting: valid invitations also count, so as not to promise an access that would not
     * fit later. Whoever is already in is never expelled, even if the company downgrades.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireSeatToInvite(Long companyId, CompanyRole role) {
        requireSeat(companyId, role, true, "Su plan incluye hasta %d usuarios, contando las invitaciones pendientes. "
            + "Amplíe el plan, suspenda a alguien o revoque una invitación");
    }

    /** Requires a free seat to activate a member who was already invited or who was suspended. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireSeatToActivate(Long companyId, CompanyRole role) {
        requireSeat(companyId, role, false, FULL);
    }

    /** An accountant who moves to another role starts taking up a seat if they were the one who did not count. */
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
        // Two simultaneous additions cannot take up the same seat.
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

    /** What does not take up one more seat is allowed even if the company already exceeds its plan (it went down from Pro to Básico). */
    private static void requireFits(Seats before, Seats after, SubscriptionPlan plan, String message) {
        if (after.taken() > before.taken() && after.taken() > plan.maxUsers()) {
            throw new ServiceException(ErrorCode.RESOURCE_EXHAUSTED, message.formatted(plan.maxUsers()));
        }
    }

    private Optional<CompanySubscription> enforcedOn(Long companyId) {
        return enforced ? subscriptions.findById(companyId) : Optional.empty();
    }
}
