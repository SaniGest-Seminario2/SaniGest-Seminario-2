package com.sanigest.notification.handlers;

import com.sanigest.contract.company.event.CompanyInvitationCreatedEvent;
import com.sanigest.notification.entity.Notification;
import com.sanigest.notification.entity.NotificationPayload;
import com.sanigest.notification.enums.NotificationChannel;
import com.sanigest.notification.enums.NotificationType;
import com.sanigest.notification.repository.InvitationObsolescenceRepository;
import com.sanigest.notification.repository.NotificationPayloadRepository;
import com.sanigest.notification.repository.NotificationRepository;

import java.time.Instant;
import java.time.format.DateTimeFormatter;

import org.springframework.stereotype.Component;

import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import com.sanigest.notification.dtos.ValidatedEvent;
import com.sanigest.notification.metrics.InboxMetrics;

/**
 * {@code company.invitation.created} v1 → una {@link Notification} EMAIL de tipo COMPANY_INVITATION.
 * <ul>
 *   <li>Vigente ({@code now < expiresAt}): Notification PENDING + {@link NotificationPayload} con los datos de
 *       plantilla y el token cifrado tal como llegó, más los metadatos del AAD.</li>
 *   <li>Vencida ({@code now >= expiresAt}): Notification EXPIRED, sin payload ni material cifrado.</li>
 * </ul>
 * No consulta Company Service, no modifica la invitación, no crea membresías, no descifra ni envía nada.
 * El id de la notificación es propio: no es el eventId ni el invitationId.
 */
@Component
public class CompanyInvitationEventHandler implements IncomingEventHandler {

    public static final String TEMPLATE_KEY = "company-invitation";
    public static final int TEMPLATE_VERSION = 1;
    /** Formato de {@code protected_data}. */
    public static final String PROTECTED_FORMAT = "company-invitation-token.v1";

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final NotificationRepository notifications;
    private final NotificationPayloadRepository payloads;
    private final InvitationObsolescenceRepository obsolescence;
    private final InboxMetrics metrics;

    public CompanyInvitationEventHandler(NotificationRepository notifications, NotificationPayloadRepository payloads,
                                         InvitationObsolescenceRepository obsolescence, InboxMetrics metrics) {
        this.notifications = notifications;
        this.payloads = payloads;
        this.obsolescence = obsolescence;
        this.metrics = metrics;
    }

    @Override
    public String eventType() {
        return CompanyInvitationCreatedEvent.EVENT_TYPE;
    }

    @Override
    public int eventVersion() {
        return CompanyInvitationCreatedEvent.EVENT_VERSION;
    }

    @Override
    public void handle(ValidatedEvent validated, Instant now) {
        var event = (CompanyInvitationCreatedEvent) validated.payload();
        var data = event.data();
        var draft = new Notification.Draft(event.eventId(), validated.sourceService(), null, data.companyId(),
            data.invitationId().toString(), NotificationType.COMPANY_INVITATION, NotificationChannel.EMAIL,
            data.recipientEmail(), TEMPLATE_KEY, TEMPLATE_VERSION, data.expiresAt());

        // Ya vencida: nace EXPIRED y nunca se envía, esté o no cerrada o reemplazada.
        if (!now.isBefore(data.expiresAt())) {
            notifications.saveAndFlush(Notification.createExpired(draft, now));
            metrics.notificationExpired();
            return;
        }
        // Obsolescencia: el reenvío renueva la vigencia (versión de entrega estrictamente creciente en Company
        // Service), y el cierre es definitivo. Se decide con la invitación bloqueada, en la transacción del Inbox.
        obsolescence.lock(data.invitationId());
        if (obsolescence.isClosed(data.invitationId())) {
            bornCancelled(draft, now, InvitationObsolescenceRepository.CLOSED);
            return;
        }
        boolean superseded = obsolescence.latestExpiration(data.invitationId())
            .map(latest -> latest.isAfter(data.expiresAt()))
            .orElse(false);
        if (superseded) {
            bornCancelled(draft, now, InvitationObsolescenceRepository.SUPERSEDED);
            return;
        }
        obsolescence.cancelOlderThan(data.invitationId(), data.expiresAt(), now);
        Notification notification = notifications.saveAndFlush(Notification.create(draft, now));
        payloads.saveAndFlush(NotificationPayload.create(notification.getId(), templateData(event),
            protectedData(event), now));
        metrics.notificationCreated();
    }

    /** Variables de la plantilla. Sin invitedBy ni datos que la plantilla no necesita. */
    /** Se registra (trazabilidad e idempotencia por eventId) pero nunca se envía; no se guarda el token cifrado. */
    private void bornCancelled(Notification.Draft draft, Instant now, String reason) {
        Notification notification = Notification.create(draft, now);
        notification.cancel(now, reason);
        notifications.saveAndFlush(notification);
    }

    static String templateData(CompanyInvitationCreatedEvent event) {
        var data = event.data();
        ObjectNode node = JSON.createObjectNode();
        node.put("invitationId", data.invitationId().toString());
        node.put("companyId", data.companyId());
        node.put("companyName", data.companyName());
        node.put("recipientEmail", data.recipientEmail());
        node.put("role", data.role());
        node.put("expiresAt", DateTimeFormatter.ISO_INSTANT.format(data.expiresAt()));
        if (data.language() != null) {
            node.put("language", data.language());
        }
        return JSON.writeValueAsString(node);
    }

    /**
     * Token cifrado sin modificar (mismos algorithm, keyId, nonce y ciphertext+tag en Base64) y los valores
     * exactos que forman el AAD v1 ({@code InvitationEncryptionContext}): el futuro worker podrá reconstruir el
     * contexto sin volver a leer el evento. No hay token en claro ni claves.
     */
    static String protectedData(CompanyInvitationCreatedEvent event) {
        var data = event.data();
        var token = event.protectedToken();
        ObjectNode node = JSON.createObjectNode();
        node.put("format", PROTECTED_FORMAT);
        ObjectNode t = node.putObject("token");
        t.put("algorithm", token.algorithm());
        t.put("keyId", token.keyId());
        t.put("nonce", token.nonce());
        t.put("ciphertext", token.ciphertext());
        ObjectNode aad = node.putObject("aad");
        aad.put("version", "v1");
        aad.put("eventId", event.eventId().toString());
        aad.put("invitationId", data.invitationId().toString());
        aad.put("companyId", data.companyId());
        aad.put("recipientEmail", data.recipientEmail());
        aad.put("eventType", event.eventType());
        aad.put("eventVersion", event.eventVersion());
        aad.put("role", data.role());
        aad.put("expiresAt", DateTimeFormatter.ISO_INSTANT.format(data.expiresAt()));
        return JSON.writeValueAsString(node);
    }
}
