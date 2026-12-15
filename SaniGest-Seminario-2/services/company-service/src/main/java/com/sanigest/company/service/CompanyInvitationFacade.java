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
 * Punto de entrada de aplicación para invitaciones: separa la llamada remota de la transacción.
 * <ol>
 *   <li>Resuelve la identidad con {@link CurrentUserResolver} (gRPC a User Service), <b>sin</b> transacción
 *       de PostgreSQL abierta.</li>
 *   <li>Delega en {@link CompanyInvitationService}, otro bean, para que su {@code @Transactional} se aplique
 *       a través del proxy (sin auto-invocación).</li>
 * </ol>
 * Los errores del resolver (UNAUTHENTICATED, PERMISSION_DENIED, UNAVAILABLE, DEADLINE_EXCEEDED) se
 * propagan sin tocar la base de datos.
 * <p>
 * Para aceptar, la identidad se resuelve con {@link CurrentUserResolver#resolveWithTokenEmail()}: el correo del
 * JWT debe coincidir con el del perfil, porque la autorización depende de ese correo.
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
            // La llamada gRPC no debe ocurrir con una transacción de PostgreSQL abierta.
            throw new IllegalStateException("CompanyInvitationFacade no debe invocarse dentro de una transacción");
        }
        var identity = currentUser.resolve();
        return invitations.createInvitation(command, identity);
    }

    /**
     * Resuelve al destinatario (gRPC, sin transacción) y delega en {@link AcceptInvitationService}. El resultado
     * se devuelve después del commit.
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
