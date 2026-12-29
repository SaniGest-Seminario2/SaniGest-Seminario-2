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
 * Registra en el Transactional Outbox la entrega de la invitación con su token <b>vigente</b>, cifrado y vinculado
 * (AAD) a los metadatos del evento. Se usa al crear y al reenviar una invitación, siempre dentro de la transacción
 * que persiste la invitación ({@link Propagation#MANDATORY}).
 * <p>
 * Ambos casos usan el mismo contrato {@code company.invitation.created.v1} y el mismo topic: semánticamente el evento
 * es "entregar al destinatario la invitación X con este token". Cada registro tiene un {@code eventId} nuevo, de modo
 * que el Inbox de Notification Service trata un reenvío como una entrega nueva y legítima, y un duplicado del mismo
 * evento como duplicado. Un evento antiguo que se entregue tarde lleva un token que ya no coincide con el hash
 * almacenado: no reactiva nada.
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

    /** @return el {@code eventId} registrado */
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
     * Registra, en la transacción que lleva la invitación a un estado terminal, que sus correos pendientes ya no son
     * útiles. Notification Service los cancela y descarta cualquier evento de entrega de esa invitación que le llegue
     * después, aunque fuera publicado antes (outbox concurrente).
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
