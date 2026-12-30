package com.sanigest.company.service;

import com.sanigest.company.config.OutboxProperties;
import com.sanigest.company.dtos.OutboxMessage;
import com.sanigest.company.entity.Company;
import com.sanigest.company.entity.CompanyInvitation;
import com.sanigest.company.repository.CompanySettingsRepository;
import com.sanigest.company.security.InvitationTokenEncryptionService;
import com.sanigest.contract.company.event.CompanyInvitationClosedEvent;
import com.sanigest.contract.company.event.CompanyInvitationCreatedEvent;
import com.sanigest.contract.company.event.InvitationEncryptionContext;

import java.time.Instant;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Records in the Transactional Outbox the invitation's delivery with its <b>current</b> token, encrypted and bound
 * (AAD) to the event's metadata. It is used when creating and when resending an invitation, always within the
 * transaction that persists the invitation ({@link Propagation#MANDATORY}).
 * <p>
 * Both cases use the same {@code company.invitation.created.v1} contract and the same topic: semantically the event
 * is "deliver invitation X to the recipient with this token". Each record has a new {@code eventId}, so Notification
 * Service's Inbox treats a resend as a new, legitimate delivery, and a duplicate of the same event as a duplicate. An
 * old event delivered late carries a token that no longer matches the stored
 * hash: it reactivates nothing.
 */
@Component
public class InvitationDeliveryOutbox {

    private final InvitationTokenEncryptionService encryption;
    private final OutboxEventService outbox;
    private final OutboxProperties outboxProperties;
    private final CompanySettingsRepository settings;

    public InvitationDeliveryOutbox(InvitationTokenEncryptionService encryption, OutboxEventService outbox,
            OutboxProperties outboxProperties, CompanySettingsRepository settings) {
        this.encryption = encryption;
        this.outbox = outbox;
        this.outboxProperties = outboxProperties;
        this.settings = settings;
    }

    /** @return the recorded {@code eventId} */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID append(CompanyInvitation invitation, Company company, String rawToken, Instant now) {
        UUID eventId = UUID.randomUUID();
        var data = new CompanyInvitationCreatedEvent.Data(invitation.getId(), company.getId(), company.getName(),
            invitation.getEmail(), invitation.getRole().name(), invitation.getInvitedBy(), invitation.getExpiresAt(),
            settings.languageOf(company.getId()));
        var protectedToken = encryption.encrypt(rawToken, InvitationEncryptionContext.forCreatedEvent(eventId, data));
        var event = CompanyInvitationCreatedEvent.of(eventId, now, data, protectedToken);
        String invitationId = invitation.getId().toString();
        outbox.append(new OutboxMessage(eventId, event.eventType(), event.eventVersion(), event.aggregateType(),
            invitationId, outboxProperties.topics().invitationDelivery(), invitationId, event));
        return eventId;
    }

    /**
     * Records, in the transaction that takes the invitation to a terminal status, that its pending emails are no
     * longer useful. Notification Service cancels them and discards any delivery event of that invitation that
     * arrives later, even if it was published before (concurrent outbox).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID appendClosed(CompanyInvitation invitation, CompanyInvitationClosedEvent.Reason reason, Instant now) {
        UUID eventId = UUID.randomUUID();
        var event = CompanyInvitationClosedEvent.of(eventId, now,
            new CompanyInvitationClosedEvent.Data(invitation.getId(), invitation.getCompany().getId(), reason));
        String invitationId = invitation.getId().toString();
        outbox.append(new OutboxMessage(eventId, event.eventType(), event.eventVersion(), event.aggregateType(),
            invitationId, outboxProperties.topics().invitationDelivery(), invitationId, event));
        return eventId;
    }
}
