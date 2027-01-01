package com.sanigest.company.utils.facade;

import com.sanigest.company.client.CurrentUserResolver;
import com.sanigest.company.dtos.command.AcceptCompanyInvitationCommand;
import com.sanigest.company.dtos.command.CreateCompanyInvitationCommand;
import com.sanigest.company.dtos.view.AcceptedCompanyInvitation;
import com.sanigest.company.dtos.view.CreatedCompanyInvitation;
import com.sanigest.company.metrics.InvitationAcceptanceMetrics;
import com.sanigest.company.service.AcceptInvitationService;
import com.sanigest.company.service.CompanyInvitationService;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import java.time.Duration;

import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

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
            throw new IllegalStateException("CompanyInvitationFacade must not be invoked inside a transaction");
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
            throw new IllegalStateException("CompanyInvitationFacade must not be invoked inside a transaction");
        }
        long started = System.nanoTime();
        try {
            var identity = currentUser.resolveWithTokenEmail();
            var accepted = acceptance.acceptInvitation(command, identity);
            acceptanceMetrics.recordSuccess(accepted.replayed(), Duration.ofNanos(System.nanoTime() - started));
            return accepted;
        } catch (ServiceException exception) {
            acceptanceMetrics.recordFailure(exception.getCode(), Duration.ofNanos(System.nanoTime() - started));
            throw exception;
        } catch (RuntimeException exception) {
            acceptanceMetrics.recordFailure(ErrorCode.INTERNAL, Duration.ofNanos(System.nanoTime() - started));
            throw exception;
        }
    }
}
