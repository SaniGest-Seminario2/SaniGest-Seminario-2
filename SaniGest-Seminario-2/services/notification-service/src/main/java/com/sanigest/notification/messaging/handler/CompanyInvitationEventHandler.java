package com.sanigest.notification.messaging.handler;

import com.sanigest.contract.company.event.CompanyInvitationCreatedEvent;
import com.sanigest.notification.dtos.ValidatedEvent;
import com.sanigest.notification.entity.Notification;
import com.sanigest.notification.entity.NotificationPayload;
import com.sanigest.notification.enums.type.NotificationChannel;
import com.sanigest.notification.enums.type.NotificationType;
import com.sanigest.notification.metrics.InboxMetrics;
import com.sanigest.notification.repository.InvitationObsolescenceRepository;
import com.sanigest.notification.repository.NotificationPayloadRepository;
import com.sanigest.notification.repository.NotificationRepository;

import java.time.Instant;
import java.time.format.DateTimeFormatter;

import org.springframework.stereotype.Component;

import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * {@code company.invitation.created} v1 → one EMAIL {@link Notification} of type COMPANY_INVITATION.
 * <ul>
 *   <li>Valid ({@code now < expiresAt}): PENDING Notification + {@link NotificationPayload} with the template
 *       data and the encrypted token exactly as it arrived, plus the AAD's metadata.</li>
 *   <li>Expired ({@code now >= expiresAt}): EXPIRED Notification, without a payload or encrypted
 *   material.</li>
 * </ul>
 * It does not query Company Service, does not modify the invitation, creates no memberships, and decrypts and
 * sends nothing.
 * The notification's id is its own: it is neither the eventId nor the invitationId.
 */
@Component
public class CompanyInvitationEventHandler implements IncomingEventHandler {

    public static final String TEMPLATE_KEY = "company-invitation";
    public static final int TEMPLATE_VERSION = 1;
    /** Format of {@code protected_data}. */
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

        // Already expired: it starts as EXPIRED and is never sent, whether or not it is closed or replaced.
        if (!now.isBefore(data.expiresAt())) {
            notifications.saveAndFlush(Notification.createExpired(draft, now));
            metrics.notificationExpired();
            return;
        }
        // Obsolescence: a resend renews the validity (strictly increasing delivery version in Company Service),
        // and the close is final. It is decided with the invitation locked, in the Inbox's transaction.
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

    /** The template's variables. Without invitedBy or data the template does not need. */
    /** It is recorded (traceability and idempotence by eventId) but never sent; the encrypted token is not stored. */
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
     * Unmodified encrypted token (same algorithm, keyId, nonce and ciphertext+tag in Base64) and the exact
     * values that form the AAD v1 ({@code InvitationEncryptionContext}): the future worker will be able to
     * rebuild the context without reading the event again. There is no clear-text token or keys.
     */
    static String protectedData(CompanyInvitationCreatedEvent event) {
        var data = event.data();
        var token = event.protectedToken();
        ObjectNode node = JSON.createObjectNode();
        node.put("format", PROTECTED_FORMAT);
        ObjectNode objectNode = node.putObject("token");
        objectNode.put("algorithm", token.algorithm());
        objectNode.put("keyId", token.keyId());
        objectNode.put("nonce", token.nonce());
        objectNode.put("ciphertext", token.ciphertext());
        ObjectNode authenticatedData = node.putObject("aad");
        authenticatedData.put("version", "v1");
        authenticatedData.put("eventId", event.eventId().toString());
        authenticatedData.put("invitationId", data.invitationId().toString());
        authenticatedData.put("companyId", data.companyId());
        authenticatedData.put("recipientEmail", data.recipientEmail());
        authenticatedData.put("eventType", event.eventType());
        authenticatedData.put("eventVersion", event.eventVersion());
        authenticatedData.put("role", data.role());
        authenticatedData.put("expiresAt", DateTimeFormatter.ISO_INSTANT.format(data.expiresAt()));
        return JSON.writeValueAsString(node);
    }
}
