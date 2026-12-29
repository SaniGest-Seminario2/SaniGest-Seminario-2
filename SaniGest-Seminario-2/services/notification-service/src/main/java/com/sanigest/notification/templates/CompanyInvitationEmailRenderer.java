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
 * Prepara el correo de una invitación empresarial (COMPANY_INVITATION por EMAIL) y devuelve un {@link RenderedEmail}.
 * <b>No envía</b>: no abre SMTP, no cambia el estado de la notificación, no incrementa intentos, no publica eventos, no
 * persiste el resultado, no crea membresías ni toca la invitación.
 * <p>
 * <b>Flujo</b> (todas las validaciones deterministas ocurren <b>antes</b> de descifrar):
 * <ol>
 *   <li>Tipo, canal, estado (PENDING sin {@code claimId}; PROCESSING con el {@code claimId} del lease) y vigencia
 *       ({@code now >= expiresAt} → {@link RenderingFailure#NOTIFICATION_EXPIRED}: no se descifra ni se renderiza, y el
 *       estado no se cambia aquí; lo hará el futuro worker).</li>
 *   <li>Datos de plantilla: lectura estricta del snapshot persistido del evento y consistencia con la notificación
 *       (invitación, empresa, destinatario, expiración). Rol invitable y traducido; nombre de empresa válido.</li>
 *   <li>Plantilla: {@code templateKey}/{@code templateVersion} contra el catálogo (sin sustituir versiones).</li>
 *   <li>Asunto validado ({@link EmailSubjectPolicy}).</li>
 *   <li>Token con {@link NotificationSecretResolver} (vuelve a comprobar elegibilidad, vigencia y la integridad AES-GCM
 *       del material). El token se cierra en cuanto se construye el enlace.</li>
 *   <li>Enlace con {@link InvitationLinkBuilder}; HTML y texto con {@link NotificationTemplateEngine}; el enlace se
 *       cierra al terminar de renderizar.</li>
 * </ol>
 * <b>Límites de la protección en memoria:</b> cerrar el token y el enlace sobrescribe sus buffers, pero el
 * {@link String} del enlace que recibe la plantilla y los cuerpos renderizados contienen el token y no pueden borrarse.
 * El futuro {@code EmailSender} debe usar el {@link RenderedEmail} de inmediato y descartarlo.
 * <p>
 * No consulta Company Service ni User Service: usa el snapshot del evento original (el nombre de la empresa es el que
 * tenía al crear la invitación). Los logs solo llevan notificationId, plantilla y motivo.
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
        // El idioma de respaldo de la plantilla debe tener textos localizados.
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
        // 1. Tipo, canal, estado y vigencia: sin descifrar nada.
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

        // 2. Datos del snapshot, validados y consistentes con la notificación.
        InvitationFacts facts = readFacts(n);

        // 3. Plantilla autorizada, en el idioma del evento o en el predeterminado si no lo trae.
        Locale requested = facts.language() == null ? properties.locale() : Locale.forLanguageTag(facts.language());
        TemplateIdentifier template = catalog.identify(n.type(), n.templateKey(), n.templateVersion(), requested);
        String language = template.language();
        String roleDisplayName = CompanyInvitationLocalization.roleDisplayName(facts.role(), language)
            .orElseThrow(() -> failure(RenderingFailure.INVALID_TEMPLATE_DATA));
        String formattedExpiration = CompanyInvitationLocalization.formatExpiration(n.expiresAt(), properties.zone(),
            template.locale());

        // 4. Asunto.
        var texts = CompanyInvitationLocalization.texts(language).orElseThrow(() -> failure(RenderingFailure.INVALID_TEMPLATE_IDENTIFIER));
        String subject = EmailSubjectPolicy.requireSafe(texts.subjectPrefix() + facts.companyName() + texts.subjectSuffix());

        // 5-6. Token → enlace (el token se cierra enseguida) → plantillas (el enlace se cierra al terminar).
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

    // ---------- datos de plantilla (snapshot del evento) ----------

    /** Campos del snapshot que usa la plantilla. {@code toString()} sin correo ni nombre de empresa. */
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
            // cae al fallo común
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
            // cae al fallo común
        }
        throw failure(RenderingFailure.INVALID_TEMPLATE_DATA);
    }

    private static NotificationRenderingException failure(RenderingFailure failure) {
        return new NotificationRenderingException(failure);
    }
}
