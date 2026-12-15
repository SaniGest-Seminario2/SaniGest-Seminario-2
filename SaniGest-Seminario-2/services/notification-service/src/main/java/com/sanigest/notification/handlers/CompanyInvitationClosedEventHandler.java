package com.sanigest.notification.handlers;

import com.sanigest.contract.company.event.CompanyInvitationClosedEvent;
import com.sanigest.notification.dtos.ValidatedEvent;
import com.sanigest.notification.repository.InvitationObsolescenceRepository;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * {@code company.invitation.closed} v1: la invitación se revocó, aceptó o rechazó. Registra el cierre (definitivo) y
 * cancela los correos de esa invitación que aún no empezaron a enviarse. Un correo cuyo SMTP ya empezó no se puede
 * retirar; su enlace ya no sirve porque Company Service rechaza la aceptación de una invitación terminal.
 *
 * <p>No depende del orden: si un evento de entrega de la misma invitación llega después, el handler de entrega ve el
 * cierre y lo registra como CANCELLED.
 */
@Component
public class CompanyInvitationClosedEventHandler implements IncomingEventHandler {

    private static final Logger log = LoggerFactory.getLogger(CompanyInvitationClosedEventHandler.class);

    private final InvitationObsolescenceRepository obsolescence;

    public CompanyInvitationClosedEventHandler(InvitationObsolescenceRepository obsolescence) {
        this.obsolescence = obsolescence;
    }

    @Override
    public String eventType() {
        return CompanyInvitationClosedEvent.EVENT_TYPE;
    }

    @Override
    public int eventVersion() {
        return CompanyInvitationClosedEvent.EVENT_VERSION;
    }

    @Override
    public void handle(ValidatedEvent validated, Instant now) {
        var event = (CompanyInvitationClosedEvent) validated.payload();
        var data = event.data();
        obsolescence.lock(data.invitationId());
        boolean recorded = obsolescence.recordClosure(data.invitationId(), data.companyId(), data.reason().name(),
            event.occurredAt(), event.eventId(), now);
        int cancelled = obsolescence.cancelAll(data.invitationId(), InvitationObsolescenceRepository.CLOSED, now);
        log.info("Invitación cerrada: invitationId={}, reason={}, cierreNuevo={}, correosCancelados={}",
            data.invitationId(), data.reason(), recorded, cancelled);
    }
}
