package com.sanigest.notification.messaging.handler;

import com.sanigest.contract.company.event.CompanyInvitationClosedEvent;
import com.sanigest.notification.dtos.ValidatedEvent;
import com.sanigest.notification.repository.InvitationObsolescenceRepository;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * {@code company.invitation.closed} v1: the invitation was revoked, accepted or declined. It records the close
 * (final) and cancels that invitation's emails that have not started being sent yet. An email whose SMTP already
 * started cannot be withdrawn; its link no longer works because Company Service rejects accepting a terminal
 * invitation.
 *
 * <p>It does not depend on the order: if a delivery event of the same invitation arrives later, the delivery handler
 * sees the close and records it as CANCELLED.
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
        log.info("Invitation closed: invitationId={}, reason={}, newClosure={}, cancelledEmails={}",
            data.invitationId(), data.reason(), recorded, cancelled);
    }
}
