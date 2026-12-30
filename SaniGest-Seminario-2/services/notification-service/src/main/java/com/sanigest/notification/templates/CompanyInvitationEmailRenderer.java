package com.sanigest.notification.templates;

import com.sanigest.notification.config.NotificationTemplateProperties;
import com.sanigest.notification.enums.NotificationChannel;
import com.sanigest.notification.enums.NotificationType;
import com.sanigest.notification.dtos.NotificationDeliveryData;
import com.sanigest.notification.exceptions.NotificationRenderingException;
import com.sanigest.notification.dtos.RenderedEmail;
import com.sanigest.notification.enums.RenderingFailure;
import com.sanigest.notification.exceptions.InvitationDecryptionException;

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
import com.sanigest.notification.dtos.CompanyInvitationTemplateData;
import com.sanigest.notification.dtos.TemplateIdentifier;
import com.sanigest.notification.metrics.RenderingMetrics;
import com.sanigest.notification.policy.EmailSubjectPolicy;
import com.sanigest.notification.policy.RecipientPolicy;
import com.sanigest.notification.security.DecryptedInvitationToken;
import com.sanigest.notification.security.NotificationSecretResolver;
import com.sanigest.notification.validation.EventValidator;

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
        CompanyInvitationLocalization.requireComplete();
        // The template's fallback language must have localized texts.
        catalog.definition(NotificationType.COMPANY_INVITATION).ifPresent(d -> d.languages().forEach(language -> {
            if (CompanyInvitationLocalization.texts(language).isEmpty()) {
                throw new IllegalStateException("Faltan textos localizados de company-invitation para " + language);
            }
        }));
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
            metrics.success(NotificationType.COMPANY_INVITATION.name(), email.template().key(), email.template().version(),
                Duration.ofNanos(System.nanoTime() - start));
            log.debug("Correo de invitación preparado (no enviado): notificationId={}, template={}",
                notification.notificationId(), email.template());
            return email;
        } catch (NotificationRenderingException e) {
            metrics.failure(NotificationType.COMPANY_INVITATION.name(), e.failure(), Duration.ofNanos(System.nanoTime() - start));
            log.warn("Correo de invitación no preparado: notificationId={}, reason={}, decryption={}, retryable={}",
                notification.notificationId(), e.failure(), e.decryptionFailure(), e.retryable());
            throw e;
        }
    }

    private RenderedEmail doRender(NotificationDeliveryData n, UUID claimId) {
        // 1. Type, channel, status and validity: without decrypting anything.
        if (n.type() != NotificationType.COMPANY_INVITATION) {
            throw failure(RenderingFailure.UNSUPPORTED_NOTIFICATION_TYPE);
        }
        if (n.channel() != NotificationChannel.EMAIL) {
            throw failure(RenderingFailure.UNSUPPORTED_NOTIFICATION_CHANNEL);
        }
        requireEligible(n, claimId);
        if (n.expiresAt() == null) {
            throw failure(RenderingFailure.INVALID_TEMPLATE_DATA);
        }
        if (!clock.instant().isBefore(n.expiresAt())) {
            throw failure(RenderingFailure.NOTIFICATION_EXPIRED);
        }

        // 2. Snapshot data, validated and consistent with the notification.
        InvitationFacts facts = readFacts(n);

        // 3. Authorized template, in the event's language or in the default one if it does not carry it.
        Locale requested = facts.language() == null ? properties.locale() : Locale.forLanguageTag(facts.language());
        TemplateIdentifier template = catalog.identify(n.type(), n.templateKey(), n.templateVersion(), requested);
        String language = template.language();
        String roleDisplayName = CompanyInvitationLocalization.roleDisplayName(facts.role(), language)
            .orElseThrow(() -> failure(RenderingFailure.INVALID_TEMPLATE_DATA));
        String formattedExpiration = CompanyInvitationLocalization.formatExpiration(n.expiresAt(), properties.zone(),
            template.locale());

        // 4. Subject.
        var texts = CompanyInvitationLocalization.texts(language).orElseThrow(() -> failure(RenderingFailure.INVALID_TEMPLATE_IDENTIFIER));
        String subject = EmailSubjectPolicy.requireSafe(texts.subjectPrefix() + facts.companyName() + texts.subjectSuffix());

        // 5-6. Token → link (the token is closed right away) → templates (the link is closed at the end).
        try (SensitiveInvitationLink link = buildLink(n.notificationId(), claimId, facts.invitationId())) {
            var data = new CompanyInvitationTemplateData(APPLICATION_NAME, facts.companyName(), n.recipient(), facts.role(),
                roleDisplayName, link.revealForRendering(), n.expiresAt(), formattedExpiration);
            Map<String, Object> variables = data.toVariables();
            String html = templates.renderHtml(template, variables);
            String text = templates.renderText(template, variables);
            return new RenderedEmail(n.notificationId(), template, n.recipient(), subject, html, text);
        }
    }

    private SensitiveInvitationLink buildLink(UUID notificationId, UUID claimId, UUID invitationId) {
        try (DecryptedInvitationToken token = secrets.resolveInvitationToken(notificationId, claimId)) {
            return links.build(invitationId, token);
        } catch (InvitationDecryptionException e) {
            throw switch (e.failure()) {
                case INVITATION_EXPIRED -> failure(RenderingFailure.NOTIFICATION_EXPIRED);
                case NOTIFICATION_NOT_ELIGIBLE -> failure(RenderingFailure.NOTIFICATION_NOT_ELIGIBLE);
                case NOTIFICATION_NOT_FOUND -> failure(RenderingFailure.NOTIFICATION_NOT_FOUND);
                default -> new NotificationRenderingException(RenderingFailure.INVITATION_DECRYPTION_FAILED, e.retryable(),
                    e.failure());
            };
        }
    }

    private static void requireEligible(NotificationDeliveryData n, UUID claimId) {
        if (n.status() == null) {
            throw failure(RenderingFailure.NOTIFICATION_NOT_ELIGIBLE);
        }
        boolean allowed = switch (n.status()) {
            case PENDING -> claimId == null;
            case PROCESSING -> claimId != null && claimId.equals(n.claimId());
            case SENT, FAILED, CANCELLED, EXPIRED, DELIVERY_UNKNOWN -> false;
        };
        if (!allowed) {
            throw failure(RenderingFailure.NOTIFICATION_NOT_ELIGIBLE);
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

    static InvitationFacts readFacts(NotificationDeliveryData n) {
        if (n.templateData() == null || !EventValidator.SOURCE_SERVICE.equals(n.sourceService())) {
            throw failure(RenderingFailure.INVALID_TEMPLATE_DATA);
        }
        JsonNode t;
        try {
            t = JSON.readTree(n.templateData());
        } catch (JacksonException e) {
            throw failure(RenderingFailure.INVALID_TEMPLATE_DATA);
        }
        if (t == null || !t.isObject()) {
            throw failure(RenderingFailure.INVALID_TEMPLATE_DATA);
        }
        UUID invitationId = uuid(text(t, "invitationId"));
        String companyName = text(t, "companyName");
        String recipientEmail = text(t, "recipientEmail");
        String role = text(t, "role");
        Instant expiresAt = instant(text(t, "expiresAt"));
        JsonNode companyId = t.get("companyId");

        boolean consistent = invitationId.toString().equals(n.referenceId())
            && companyId != null && companyId.isIntegralNumber() && companyId.canConvertToLong()
            && Objects.equals(companyId.longValue(), n.companyId())
            && recipientMatches(recipientEmail, n.recipient())
            && expiresAt.truncatedTo(ChronoUnit.MICROS).equals(n.expiresAt());
        if (!consistent) {
            throw failure(RenderingFailure.INVALID_TEMPLATE_DATA);
        }
        if (companyName.isBlank() || companyName.length() > COMPANY_NAME_MAX || CONTROL.matcher(companyName).find()
            || !EmailSubjectPolicy.isSafeFragment(companyName)) {
            throw failure(RenderingFailure.INVALID_TEMPLATE_DATA);
        }
        return new InvitationFacts(invitationId, companyName.strip(), role,
            t.hasNonNull("language") ? text(t, "language") : null);
    }

    private static boolean recipientMatches(String snapshotRecipient, String notificationRecipient) {
        try {
            String normalized = RecipientPolicy.normalize(NotificationChannel.EMAIL, notificationRecipient);
            return normalized.equals(notificationRecipient)
                && RecipientPolicy.normalize(NotificationChannel.EMAIL, snapshotRecipient).equals(normalized);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static String text(JsonNode parent, String name) {
        JsonNode node = parent.get(name);
        if (node == null || !node.isString() || node.stringValue().isEmpty()) {
            throw failure(RenderingFailure.INVALID_TEMPLATE_DATA);
        }
        return node.stringValue();
    }

    private static UUID uuid(String text) {
        try {
            UUID value = UUID.fromString(text);
            if (value.toString().equals(text)) {
                return value;
            }
        } catch (IllegalArgumentException e) {
            // falls through to the common failure
        }
        throw failure(RenderingFailure.INVALID_TEMPLATE_DATA);
    }

    private static Instant instant(String text) {
        try {
            Instant value = Instant.parse(text);
            if (DateTimeFormatter.ISO_INSTANT.format(value).equals(text)) {
                return value;
            }
        } catch (DateTimeParseException e) {
            // falls through to the common failure
        }
        throw failure(RenderingFailure.INVALID_TEMPLATE_DATA);
    }

    private static NotificationRenderingException failure(RenderingFailure failure) {
        return new NotificationRenderingException(failure);
    }
}
