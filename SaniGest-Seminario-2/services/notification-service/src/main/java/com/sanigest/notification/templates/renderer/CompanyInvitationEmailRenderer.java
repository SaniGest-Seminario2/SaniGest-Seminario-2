package com.sanigest.notification.templates.renderer;

import com.sanigest.contract.company.event.CompanyInvitationCreatedEvent;
import com.sanigest.notification.config.properties.NotificationTemplateProperties;
import com.sanigest.notification.dtos.CompanyInvitationTemplateData;
import com.sanigest.notification.dtos.NotificationDeliveryData;
import com.sanigest.notification.dtos.RenderedEmail;
import com.sanigest.notification.dtos.TemplateIdentifier;
import com.sanigest.notification.enums.failure.RenderingFailure;
import com.sanigest.notification.enums.type.NotificationChannel;
import com.sanigest.notification.enums.type.NotificationType;
import com.sanigest.notification.exceptions.InvitationDecryptionException;
import com.sanigest.notification.exceptions.NotificationRenderingException;
import com.sanigest.notification.messaging.validation.EventValidator;
import com.sanigest.notification.metrics.RenderingMetrics;
import com.sanigest.notification.policy.EmailSubjectPolicy;
import com.sanigest.notification.policy.RecipientPolicy;
import com.sanigest.notification.security.DecryptedInvitationToken;
import com.sanigest.notification.security.NotificationSecretResolver;
import com.sanigest.notification.templates.NotificationTemplateCatalog;
import com.sanigest.notification.templates.NotificationTemplateEngine;
import com.sanigest.notification.utils.builder.InvitationLinkBuilder;
import com.sanigest.notification.utils.builder.SensitiveInvitationLink;
import com.sanigest.notification.utils.text.EmailTexts;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Prepares the email of a company invitation (COMPANY_INVITATION by EMAIL) and returns a {@link RenderedEmail}. <b>It
 * does not send</b>: it does not open SMTP, change the notification's status, increment attempts, publish events,
 * persist the result, create memberships or touch the invitation.
 * <p>
 * <b>Flow</b> (all the deterministic validations happen <b>before</b> decrypting):
 * <ol>
 *   <li>Type, channel, status (PENDING without a {@code claimId}; PROCESSING with the lease's {@code claimId}) and
 *   validity
 *       ({@code now >= expiresAt} → {@link RenderingFailure#NOTIFICATION_EXPIRED}: it is neither decrypted nor
 *       rendered, and the
 *       status is not changed here; the future worker will do it).</li>
 *   <li>Template data: strict reading of the event's persisted snapshot and consistency with the notification
 *       (invitation, company, recipient, expiration). Role invitable and translated; valid company name.</li>
 *   <li>Template: {@code templateKey}/{@code templateVersion} against the catalog (without replacing versions).</li>
 *   <li>Validated subject ({@link EmailSubjectPolicy}).</li>
 *   <li>Token with {@link NotificationSecretResolver} (it checks eligibility, validity and the AES-GCM integrity
 *       of the material again). The token is closed as soon as the link is built.</li>
 *   <li>Link with {@link InvitationLinkBuilder}; HTML and text with {@link NotificationTemplateEngine}; the link is
 *       closed when rendering finishes.</li>
 * </ol>
 * <b>Limits of the in-memory protection:</b> closing the token and the link overwrites their buffers, but the link's
 * {@link String} that the template receives and the rendered bodies contain the token and cannot be erased.
 * The future {@code EmailSender} must use the {@link RenderedEmail} immediately and discard it.
 * <p>
 * It queries neither Company Service nor User Service: it uses the original event's snapshot (the company's name is the
 * one it had when the invitation was created). The logs only carry notificationId, template and reason.
 */
@Component
public class CompanyInvitationEmailRenderer implements NotificationRenderer {

    private static final Logger log = LoggerFactory.getLogger(CompanyInvitationEmailRenderer.class);

    public static final String APPLICATION_NAME = "SaniGest";
    static final int COMPANY_NAME_MAX = 150;

    private static final Pattern CONTROL = Pattern.compile("\\p{Cntrl}");
    private static final JsonMapper JSON = JsonMapper.builder()
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .build();

    private final NotificationSecretResolver secrets;
    private final InvitationLinkBuilder links;
    private final NotificationTemplateEngine templates;
    private final NotificationTemplateCatalog catalog;
    private final NotificationTemplateProperties properties;
    private final RenderingMetrics metrics;
    private final Clock clock;

    public CompanyInvitationEmailRenderer(NotificationSecretResolver secrets, InvitationLinkBuilder links,
                                          NotificationTemplateEngine templates, NotificationTemplateCatalog catalog,
                                          NotificationTemplateProperties properties, RenderingMetrics metrics, Clock clock) {
        this.secrets = Objects.requireNonNull(secrets, "secrets");
        this.links = Objects.requireNonNull(links, "links");
        this.templates = Objects.requireNonNull(templates, "templates");
        this.catalog = Objects.requireNonNull(catalog, "catalog");
        this.properties = Objects.requireNonNull(properties, "properties");
        this.metrics = Objects.requireNonNull(metrics, "metrics");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public NotificationType supportedType() {
        return NotificationType.COMPANY_INVITATION;
    }

    @Override
    public NotificationChannel supportedChannel() {
        return NotificationChannel.EMAIL;
    }

    @Override
    public RenderedEmail render(NotificationDeliveryData notification, UUID claimId) {
        Objects.requireNonNull(notification, "notification");
        long start = System.nanoTime();
        try {
            RenderedEmail email = doRender(notification, claimId);
            metrics.recordSuccess(NotificationType.COMPANY_INVITATION.name(), email.template().key(),
                email.template().version(),
                Duration.ofNanos(System.nanoTime() - start));
            log.debug("Invitation email prepared (not sent): notificationId={}, template={}",
                notification.notificationId(), email.template());
            return email;
        } catch (NotificationRenderingException exception) {
            metrics.recordFailure(NotificationType.COMPANY_INVITATION.name(), exception.failure(),
                Duration.ofNanos(System.nanoTime() - start));
            log.warn("Invitation email not prepared: notificationId={}, reason={}, decryption={}, retryable={}",
                notification.notificationId(), exception.failure(), exception.decryptionFailure(),
                exception.retryable());
            throw exception;
        }
    }

    private RenderedEmail doRender(NotificationDeliveryData delivery, UUID claimId) {
        // 1. Type, channel, status and validity: without decrypting anything.
        if (delivery.type() != NotificationType.COMPANY_INVITATION) {
            throw renderingFailure(RenderingFailure.UNSUPPORTED_NOTIFICATION_TYPE);
        }
        if (delivery.channel() != NotificationChannel.EMAIL) {
            throw renderingFailure(RenderingFailure.UNSUPPORTED_NOTIFICATION_CHANNEL);
        }
        requireEligible(delivery, claimId);
        if (delivery.expiresAt() == null) {
            throw renderingFailure(RenderingFailure.INVALID_TEMPLATE_DATA);
        }
        if (!clock.instant().isBefore(delivery.expiresAt())) {
            throw renderingFailure(RenderingFailure.NOTIFICATION_EXPIRED);
        }

        // 2. Snapshot data, validated and consistent with the notification.
        InvitationFacts facts = readFacts(delivery);

        // 3. Authorized template, in the event's language or in the default one if it does not carry it.
        Locale requested = facts.language() == null ? properties.locale() : Locale.forLanguageTag(facts.language());
        TemplateIdentifier template = catalog.identify(delivery.type(), delivery.templateKey(),
            delivery.templateVersion(), requested);
        if (!CompanyInvitationCreatedEvent.INVITABLE_ROLES.contains(facts.role())) {
            throw renderingFailure(RenderingFailure.INVALID_TEMPLATE_DATA);
        }
        var texts = EmailTexts.of(template);
        String roleDisplayName = texts.text("role." + facts.role());
        // The original expiration: it is neither modified nor recalculated.
        String formattedExpiration = texts.format("invitation.expiration")
            .format(delivery.expiresAt().atZone(properties.zone()));

        // 4. Subject.
        String subject = EmailSubjectPolicy.requireSafe(texts.text("invitation.subject", Map.of("company", facts.companyName())));

        // 5-6. Token → link (the token is closed right away) → templates (the link is closed at the end).
        try (SensitiveInvitationLink link = buildLink(delivery.notificationId(), claimId, facts.invitationId())) {
            var data = new CompanyInvitationTemplateData(APPLICATION_NAME, facts.companyName(), delivery.recipient(),
                facts.role(),
                roleDisplayName, link.revealForRendering(), delivery.expiresAt(), formattedExpiration);
            Map<String, Object> variables = data.toVariables();
            String html = templates.renderHtml(template, variables);
            String text = templates.renderText(template, variables);
            return new RenderedEmail(delivery.notificationId(), template, delivery.recipient(), subject, html, text);
        }
    }

    private SensitiveInvitationLink buildLink(UUID notificationId, UUID claimId, UUID invitationId) {
        try (DecryptedInvitationToken token = secrets.resolveInvitationToken(notificationId, claimId)) {
            return links.build(invitationId, token);
        } catch (InvitationDecryptionException exception) {
            throw switch (exception.failure()) {
                case INVITATION_EXPIRED -> renderingFailure(RenderingFailure.NOTIFICATION_EXPIRED);
                case NOTIFICATION_NOT_ELIGIBLE -> renderingFailure(RenderingFailure.NOTIFICATION_NOT_ELIGIBLE);
                case NOTIFICATION_NOT_FOUND -> renderingFailure(RenderingFailure.NOTIFICATION_NOT_FOUND);
                default -> new NotificationRenderingException(RenderingFailure.INVITATION_DECRYPTION_FAILED,
                    exception.retryable(),
                    exception.failure());
            };
        }
    }

    private static void requireEligible(NotificationDeliveryData delivery, UUID claimId) {
        if (delivery.status() == null) {
            throw renderingFailure(RenderingFailure.NOTIFICATION_NOT_ELIGIBLE);
        }
        boolean allowed = switch (delivery.status()) {
            case PENDING -> claimId == null;
            case PROCESSING -> claimId != null && claimId.equals(delivery.claimId());
            case SENT, FAILED, CANCELLED, EXPIRED, DELIVERY_UNKNOWN -> false;
        };
        if (!allowed) {
            throw renderingFailure(RenderingFailure.NOTIFICATION_NOT_ELIGIBLE);
        }
    }

    // ---------- template data (the event's snapshot) ----------

    /** Fields of the snapshot that the template uses. {@code toString()} without email or company name. */
    record InvitationFacts(UUID invitationId, String companyName, String role, String language) {
        @Override
        public String toString() {
            return "InvitationFacts[invitationId=" + invitationId + ", role=" + role + "]";
        }
    }

    static InvitationFacts readFacts(NotificationDeliveryData delivery) {
        if (delivery.templateData() == null || !EventValidator.SOURCE_SERVICE.equals(delivery.sourceService())) {
            throw renderingFailure(RenderingFailure.INVALID_TEMPLATE_DATA);
        }
        JsonNode recipient;
        try {
            recipient = JSON.readTree(delivery.templateData());
        } catch (JacksonException exception) {
            throw renderingFailure(RenderingFailure.INVALID_TEMPLATE_DATA);
        }
        if (recipient == null || !recipient.isObject()) {
            throw renderingFailure(RenderingFailure.INVALID_TEMPLATE_DATA);
        }
        UUID invitationId = parseUuid(requireText(recipient, "invitationId"));
        String companyName = requireText(recipient, "companyName");
        String recipientEmail = requireText(recipient, "recipientEmail");
        String role = requireText(recipient, "role");
        Instant expiresAt = parseInstant(requireText(recipient, "expiresAt"));
        JsonNode companyId = recipient.get("companyId");

        boolean consistent = invitationId.toString().equals(delivery.referenceId())
            && companyId != null && companyId.isIntegralNumber() && companyId.canConvertToLong()
            && Objects.equals(companyId.longValue(), delivery.companyId())
            && recipientMatches(recipientEmail, delivery.recipient())
            && expiresAt.truncatedTo(ChronoUnit.MICROS).equals(delivery.expiresAt());
        if (!consistent) {
            throw renderingFailure(RenderingFailure.INVALID_TEMPLATE_DATA);
        }
        if (companyName.isBlank() || companyName.length() > COMPANY_NAME_MAX || CONTROL.matcher(companyName).find()
            || !EmailSubjectPolicy.isSafeFragment(companyName)) {
            throw renderingFailure(RenderingFailure.INVALID_TEMPLATE_DATA);
        }
        return new InvitationFacts(invitationId, companyName.strip(), role,
            recipient.hasNonNull("language") ? requireText(recipient, "language") : null);
    }

    private static boolean recipientMatches(String snapshotRecipient, String notificationRecipient) {
        try {
            String normalized = RecipientPolicy.normalize(NotificationChannel.EMAIL, notificationRecipient);
            return normalized.equals(notificationRecipient)
                && RecipientPolicy.normalize(NotificationChannel.EMAIL, snapshotRecipient).equals(normalized);
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    private static String requireText(JsonNode parent, String name) {
        JsonNode node = parent.get(name);
        if (node == null || !node.isString() || node.stringValue().isEmpty()) {
            throw renderingFailure(RenderingFailure.INVALID_TEMPLATE_DATA);
        }
        return node.stringValue();
    }

    private static UUID parseUuid(String text) {
        try {
            UUID value = UUID.fromString(text);
            if (value.toString().equals(text)) {
                return value;
            }
        } catch (IllegalArgumentException exception) {
            // falls through to the common failure
        }
        throw renderingFailure(RenderingFailure.INVALID_TEMPLATE_DATA);
    }

    private static Instant parseInstant(String text) {
        try {
            Instant value = Instant.parse(text);
            if (DateTimeFormatter.ISO_INSTANT.format(value).equals(text)) {
                return value;
            }
        } catch (DateTimeParseException exception) {
            // falls through to the common failure
        }
        throw renderingFailure(RenderingFailure.INVALID_TEMPLATE_DATA);
    }

    private static NotificationRenderingException renderingFailure(RenderingFailure failure) {
        return new NotificationRenderingException(failure);
    }
}
