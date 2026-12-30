package com.sanigest.notification.templates;

import com.sanigest.notification.enums.NotificationType;
import com.sanigest.notification.exceptions.NotificationRenderingException;
import com.sanigest.notification.enums.RenderingFailure;

import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import com.sanigest.notification.dtos.TemplateIdentifier;
import com.sanigest.notification.handlers.CollectionReminderEventHandler;
import com.sanigest.notification.handlers.CompanyInvitationEventHandler;
import com.sanigest.notification.handlers.InvoiceIssuedEventHandler;
import com.sanigest.notification.handlers.SubscriptionNoticeEventHandler;

/**
 * Catálogo cerrado de plantillas: qué plantilla corresponde a cada {@link NotificationType}, con qué versiones, idiomas
 * y variables. Es código versionado junto a los recursos: no hay plantillas en PostgreSQL, ni CMS, ni descubrimiento
 * por reflexión. Añadir una plantilla = añadir sus recursos y una entrada aquí.
 * <p>
 * <b>Ubicación</b> (classpath, dentro del JAR): {@value #ROOT}{@code <key>/v<version>/<idioma>/email.html|email.txt}.
 * La ruta se construye solo con valores del catálogo (clave, versión e idioma registrados): un dato externo nunca se
 * convierte en ruta.
 * <p>
 * <b>Versionado</b>: la versión es la que guardó la {@code Notification} ({@code template_version}). Si no está
 * soportada se informa {@link RenderingFailure#TEMPLATE_VERSION_NOT_SUPPORTED}; nunca se usa otra versión en silencio.
 * Una versión publicada no se edita de forma incompatible: los cambios de variables o de sentido crean {@code v2}.
 * <p>
 * <b>Idioma</b>: se busca el idioma del locale solicitado ({@code es-DO → es}, {@code en-US → en}). Si la plantilla no
 * existe en ese idioma se usa su idioma predeterminado (hoy {@code es} para todas). El locale efectivo conserva la
 * región solicitada cuando el idioma coincide ({@code es-DO}), para formatear fechas. Lo que recibe el cliente de una
 * empresa (factura y recordatorio de cobro) solo existe en español.
 */
public class NotificationTemplateCatalog {

    /** Raíz de las plantillas en el classpath. */
    public static final String ROOT = "templates/notifications/";

    /** Variables de {@code company-invitation} v1 (todas obligatorias, todas texto). */
    public static final Set<String> COMPANY_INVITATION_VARIABLES = Set.of(
        "applicationName", "companyName", "recipientEmail", "roleDisplayName", "invitationLink", "formattedExpiration");

    /** Variables de {@code invoice-issued} v1 (obligatorias, todas texto ya formateado). */
    public static final Set<String> INVOICE_ISSUED_VARIABLES = Set.of(
        "applicationName", "companyName", "customerName", "invoiceNumber", "fiscalReceipt", "issueDate",
        "paymentTerms", "subtotal", "discount", "itbis", "total", "contact", "footer");

    /** Variables que {@code invoice-issued} v1 muestra solo si llegan: RNC del emisor, propina e impuestos, y sello de la DGII. */
    public static final Set<String> INVOICE_ISSUED_OPTIONAL = Set.of(
        "issuerTaxId", "addedTaxes", "testNotice", "securityCode", "signedAt", "qrUrl", "qrImage");

    /** Variables de {@code subscription-notice} v1 (obligatorias, todas texto ya formateado). */
    public static final Set<String> SUBSCRIPTION_NOTICE_VARIABLES = Set.of(
        "applicationName", "companyName", "heading", "message", "planName", "actionLabel", "actionLink");

    /** Detalle que {@code subscription-notice} v1 muestra solo si llega. */
    public static final Set<String> SUBSCRIPTION_NOTICE_OPTIONAL = Set.of(
        "amount", "card", "declineReason", "dateLabel", "date", "supportMessage");

    /** Variables de {@code collection-reminder} v1 (obligatorias, todas texto ya formateado). */
    public static final Set<String> COLLECTION_REMINDER_VARIABLES = Set.of(
        "applicationName", "companyName", "customerName", "message", "documents", "total", "contact");

    /** Variables que {@code collection-reminder} v1 muestra solo si llegan. */
    public static final Set<String> COLLECTION_REMINDER_OPTIONAL = Set.of("issuerTaxId");

    /** Las únicas variables que admiten saltos de línea: van solo en el cuerpo (texto libre o una cuenta por línea). */
    static final Set<String> MULTILINE = Set.of("supportMessage", "documents");

    private static final Pattern RESOURCE = Pattern.compile("[a-z0-9]+(?:-[a-z0-9]+)*/v[1-9][0-9]{0,3}/[a-z]{2,3}/email\\.(?:html|txt)");

    /**
     * @param type            tipo de notificación que la usa
     * @param key             clave (igual a {@code Notification.templateKey})
     * @param versions        versiones disponibles
     * @param languages       idiomas disponibles en todas sus versiones
     * @param defaultLanguage idioma de respaldo, incluido en {@code languages}
     * @param variables       variables obligatorias
     * @param optional        variables que la plantilla admite que falten
     */
    public record Definition(NotificationType type, String key, Set<Integer> versions, Set<String> languages,
                             String defaultLanguage, Set<String> variables, Set<String> optional) {
        public Definition {
            Objects.requireNonNull(type, "type");
            // Valida la forma de la clave y del idioma predeterminado.
            new TemplateIdentifier(key, 1, Locale.forLanguageTag(Objects.requireNonNull(defaultLanguage, "defaultLanguage")));
            versions = Set.copyOf(versions);
            languages = Set.copyOf(languages);
            variables = Set.copyOf(variables);
            optional = Set.copyOf(optional);
            if (versions.isEmpty() || languages.isEmpty() || !languages.contains(defaultLanguage) || variables.isEmpty()) {
                throw new IllegalArgumentException("definición de plantilla incompleta: " + key);
            }
        }
    }

    /** Recursos y variables de una plantilla concreta (clave, versión e idioma ya autorizados). */
    public record ResolvedTemplate(TemplateIdentifier identifier, String htmlResource, String textResource,
                                   Set<String> variables, Set<String> optional) {}

    private final Map<NotificationType, Definition> definitions;

    public NotificationTemplateCatalog() {
        this(Map.of(
            NotificationType.COMPANY_INVITATION, new Definition(NotificationType.COMPANY_INVITATION,
                CompanyInvitationEventHandler.TEMPLATE_KEY, Set.of(1), Set.of("es", "en"), "es", COMPANY_INVITATION_VARIABLES,
                Set.of()),
            NotificationType.INVOICE_ISSUED, new Definition(NotificationType.INVOICE_ISSUED,
                InvoiceIssuedEventHandler.TEMPLATE_KEY, Set.of(1), Set.of("es"), "es", INVOICE_ISSUED_VARIABLES,
                INVOICE_ISSUED_OPTIONAL),
            NotificationType.SUBSCRIPTION_NOTICE, new Definition(NotificationType.SUBSCRIPTION_NOTICE,
                SubscriptionNoticeEventHandler.TEMPLATE_KEY, Set.of(1), Set.of("es", "en"), "es", SUBSCRIPTION_NOTICE_VARIABLES,
                SUBSCRIPTION_NOTICE_OPTIONAL),
            NotificationType.COLLECTION_REMINDER, new Definition(NotificationType.COLLECTION_REMINDER,
                CollectionReminderEventHandler.TEMPLATE_KEY, Set.of(1), Set.of("es"), "es", COLLECTION_REMINDER_VARIABLES,
                COLLECTION_REMINDER_OPTIONAL)));
    }

    NotificationTemplateCatalog(Map<NotificationType, Definition> definitions) {
        var copy = new EnumMap<NotificationType, Definition>(NotificationType.class);
        definitions.forEach((type, definition) -> {
            if (definition.type() != type) {
                throw new IllegalArgumentException("definición registrada con otro tipo: " + type);
            }
            copy.put(type, definition);
        });
        this.definitions = Map.copyOf(copy);
    }

    public Optional<Definition> definition(NotificationType type) {
        return type == null ? Optional.empty() : Optional.ofNullable(definitions.get(type));
    }

    /**
     * Valida los metadatos de una notificación contra el catálogo y devuelve la plantilla a usar.
     *
     * @throws NotificationRenderingException UNSUPPORTED_NOTIFICATION_TYPE, INVALID_TEMPLATE_IDENTIFIER o
     *                                        TEMPLATE_VERSION_NOT_SUPPORTED
     */
    public TemplateIdentifier identify(NotificationType type, String key, Integer version, Locale requested) {
        Definition definition = type == null ? null : definitions.get(type);
        if (definition == null) {
            throw new NotificationRenderingException(RenderingFailure.UNSUPPORTED_NOTIFICATION_TYPE);
        }
        if (key == null || !definition.key().equals(key) || version == null || version <= 0
            || version > TemplateIdentifier.VERSION_MAX) {
            throw new NotificationRenderingException(RenderingFailure.INVALID_TEMPLATE_IDENTIFIER);
        }
        if (!definition.versions().contains(version)) {
            throw new NotificationRenderingException(RenderingFailure.TEMPLATE_VERSION_NOT_SUPPORTED);
        }
        Objects.requireNonNull(requested, "requested");
        Locale effective = definition.languages().contains(requested.getLanguage())
            ? requested
            : Locale.forLanguageTag(definition.defaultLanguage());
        return new TemplateIdentifier(key, version, effective);
    }

    /**
     * Ubicación de los recursos de una plantilla. No aplica respaldos: el identificador debe estar autorizado tal cual
     * (normalmente proviene de {@link #identify}).
     *
     * @throws NotificationRenderingException INVALID_TEMPLATE_IDENTIFIER o TEMPLATE_VERSION_NOT_SUPPORTED
     */
    public ResolvedTemplate resolve(TemplateIdentifier identifier) {
        Objects.requireNonNull(identifier, "identifier");
        Definition definition = definitions.values().stream()
            .filter(d -> d.key().equals(identifier.key()))
            .findFirst()
            .orElseThrow(() -> new NotificationRenderingException(RenderingFailure.INVALID_TEMPLATE_IDENTIFIER));
        if (!definition.versions().contains(identifier.version())) {
            throw new NotificationRenderingException(RenderingFailure.TEMPLATE_VERSION_NOT_SUPPORTED);
        }
        if (!definition.languages().contains(identifier.language())) {
            throw new NotificationRenderingException(RenderingFailure.INVALID_TEMPLATE_IDENTIFIER);
        }
        // Valores del catálogo, no del identificador recibido.
        String base = definition.key() + "/v" + identifier.version() + "/"
            + definition.languages().stream().filter(identifier.language()::equals).findFirst().orElseThrow() + "/email";
        String html = base + ".html";
        String text = base + ".txt";
        if (!RESOURCE.matcher(html).matches() || !RESOURCE.matcher(text).matches()) {
            throw new NotificationRenderingException(RenderingFailure.INVALID_TEMPLATE_IDENTIFIER);
        }
        return new ResolvedTemplate(identifier, html, text, definition.variables(), definition.optional());
    }

    /**
     * Comprueba al arrancar que todos los recursos del catálogo existen en el classpath (también dentro del JAR).
     *
     * @throws IllegalStateException con el nombre del recurso que falta (nunca datos de notificaciones)
     */
    public void verifyResources(ClassLoader classLoader) {
        for (Definition d : definitions.values()) {
            for (int version : d.versions()) {
                for (String language : d.languages()) {
                    ResolvedTemplate t = resolve(new TemplateIdentifier(d.key(), version, Locale.forLanguageTag(language)));
                    for (String resource : new String[] {t.htmlResource(), t.textResource()}) {
                        if (classLoader.getResource(ROOT + resource) == null) {
                            throw new IllegalStateException("Falta la plantilla " + ROOT + resource);
                        }
                    }
                }
            }
        }
    }
}
