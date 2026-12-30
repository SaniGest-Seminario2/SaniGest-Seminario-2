package com.sanigest.company.service;

import com.sanigest.company.dtos.AcceptCompanyInvitationCommand;
import com.sanigest.company.dtos.AcceptedCompanyInvitation;
import com.sanigest.company.dtos.CreateCompanyInvitationCommand;
import com.sanigest.company.dtos.CreatedCompanyInvitation;
import com.sanigest.company.metrics.InvitationAcceptanceMetrics;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.time.Duration;

import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import com.sanigest.company.client.CurrentUserResolver;

/**
 * Application entry point for invitations: it separates the remote call from the transaction.
 * <ol>
 *   <li>It resolves the identity with {@link CurrentUserResolver} (gRPC to User Service), <b>without</b> an
 *   open
 *       PostgreSQL transaction.</li>
 *   <li>It delegates to {@link CompanyInvitationService}, another bean, so that its {@code @Transactional} is
 *   applied
 *       through the proxy (no self-invocation).</li>
 * </ol>
 * The resolver's errors (UNAUTHENTICATED, PERMISSION_DENIED, UNAVAILABLE, DEADLINE_EXCEEDED) are propagated
 * without touching the database.
 * <p>
 * To accept, the identity is resolved with {@link CurrentUserResolver#resolveWithTokenEmail()}: the JWT's email
 * must match the profile's, because the authorization depends on that email.
 */
@Component
public class CompanyInvitationFacade {

    private final CurrentUserResolver currentUser;
    private final CompanyInvitationService invitations;
    private final AcceptInvitationService acceptance;
    private final InvitationAcceptanceMetrics acceptanceMetrics;

    public CompanyInvitationFacade(CurrentUserResolver currentUser, CompanyInvitationService invitations,
            AcceptInvitationService acceptance, InvitationAcceptanceMetrics acceptanceMetrics) {
        this.currentUser = currentUser;
        this.invitations = invitations;
        this.acceptance = acceptance;
        this.acceptanceMetrics = acceptanceMetrics;
    }

    public CreatedCompanyInvitation createInvitation(CreateCompanyInvitationCommand command) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            // The gRPC call must not happen with a PostgreSQL transaction open.
            throw new IllegalStateException("CompanyInvitationFacade no debe invocarse dentro de una transacción");
        }
        var identity = currentUser.resolve();
        return invitations.createInvitation(command, identity);
    }

    /**
     * Resolves the recipient (gRPC, without a transaction) and delegates to {@link AcceptInvitationService}. The
     * result is returned after the commit.
     */
    public AcceptedCompanyInvitation acceptInvitation(AcceptCompanyInvitationCommand command) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("CompanyInvitationFacade no debe invocarse dentro de una transacción");
        }
        long started = System.nanoTime();
        try {
            var identity = currentUser.resolveWithTokenEmail();
            var accepted = acceptance.acceptInvitation(command, identity);
            acceptanceMetrics.succeeded(accepted.replayed(), Duration.ofNanos(System.nanoTime() - started));
            return accepted;
        } catch (ServiceException e) {
            acceptanceMetrics.failed(e.getCode(), Duration.ofNanos(System.nanoTime() - started));
            throw e;
        } catch (RuntimeException e) {
            acceptanceMetrics.failed(ErrorCode.INTERNAL, Duration.ofNanos(System.nanoTime() - started));
            throw e;
        }
    }
}
