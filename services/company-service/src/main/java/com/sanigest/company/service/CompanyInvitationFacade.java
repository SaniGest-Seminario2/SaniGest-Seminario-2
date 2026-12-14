package com.sanigest.company.service;

import com.sanigest.company.dtos.CreateCompanyInvitationCommand;
import com.sanigest.company.dtos.CreatedCompanyInvitation;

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
 * propagan sin tocar la base de datos. Todavía no hay endpoint que lo use.
 */
@Component
public class CompanyInvitationFacade {

    private final CurrentUserResolver currentUser;
    private final CompanyInvitationService invitations;

    public CompanyInvitationFacade(CurrentUserResolver currentUser, CompanyInvitationService invitations) {
        this.currentUser = currentUser;
        this.invitations = invitations;
    }

    public CreatedCompanyInvitation createInvitation(CreateCompanyInvitationCommand command) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            // La llamada gRPC no debe ocurrir con una transacción de PostgreSQL abierta.
            throw new IllegalStateException("CompanyInvitationFacade no debe invocarse dentro de una transacción");
        }
        var identity = currentUser.resolve();
        return invitations.createInvitation(command, identity);
    }
}
