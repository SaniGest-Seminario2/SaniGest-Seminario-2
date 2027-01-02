package com.sanigest.notification.templates;

import com.sanigest.notification.dtos.TemplateIdentifier;
import com.sanigest.notification.enums.failure.RenderingFailure;
import com.sanigest.notification.enums.type.NotificationType;
import com.sanigest.notification.exceptions.NotificationRenderingException;
import com.sanigest.notification.messaging.handler.CollectionReminderEventHandler;
import com.sanigest.notification.messaging.handler.CompanyInvitationEventHandler;
import com.sanigest.notification.messaging.handler.InvoiceIssuedEventHandler;
import com.sanigest.notification.messaging.handler.SubscriptionNoticeEventHandler;
import com.sanigest.validation.utils.text.Languages;

import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Closed catalog of templates: which template corresponds to each {@link NotificationType}, with which versions,
 * languages and variables. It is code versioned next to the resources: there are no templates in PostgreSQL, no CMS and
 * no discovery through reflection. Adding a template = adding its resources and an entry here.
 * <p>
 * <b>Location</b> (classpath, inside the JAR): {@value #ROOT}{@code <key>/v<version>/<language>/email.html|email.txt}.
 * The path is built only with values from the catalog (registered key, version and language): external data never
 * becomes a path.
 * <p>
 * <b>Versioning</b>: the version is the one the {@code Notification} stored ({@code template_version}). If it is not
 * supported, {@link RenderingFailure#TEMPLATE_VERSION_NOT_SUPPORTED} is reported; another version is never used
 * silently.
 * A published version is not edited in an incompatible way: changes in variables or in meaning create {@code v2}.
 * <p>
 * <b>Language</b>: the requested locale's language is looked up ({@code es-DO → es}, {@code en-US → en}). If the
 * template does not exist in that language, its default language is used (today {@code es} for all of them). The
 * effective locale keeps the requested region when the language matches ({@code es-DO}), to format dates. Every template
 * exists in all the languages of the application ({@link Languages#SUPPORTED}).
 */
public class NotificationTemplateCatalog {

    /** Root of the templates in the classpath. */
    public static final String ROOT = "templates/notifications/";

    /** {@code es}, {@code en}: a new language of the application needs its templates to start. */
    private static final Set<String> LANGUAGES = Languages.SUPPORTED.stream()
        .map(tag -> Locale.forLanguageTag(tag).getLanguage()).collect(Collectors.toUnmodifiableSet());

    /** Variables of {@code company-invitation} v1 (all required, all text). */
    public static final Set<String> COMPANY_INVITATION_VARIABLES = Set.of(
        "applicationName", "companyName", "recipientEmail", "roleDisplayName", "invitationLink", "formattedExpiration");

    /** Variables of {@code invoice-issued} v1 (required, all already formatted text). */
    public static final Set<String> INVOICE_ISSUED_VARIABLES = Set.of(
        "applicationName", "companyName", "customerName", "invoiceNumber", "fiscalReceipt", "issueDate",
        "paymentTerms", "subtotal", "discount", "itbis", "total", "contact", "footer");

    /** Variables that {@code invoice-issued} v1 shows only if they arrive: the issuer's RNC, tip and taxes, and the DGII's stamp. */
    public static final Set<String> INVOICE_ISSUED_OPTIONAL = Set.of(
        "issuerTaxId", "addedTaxes", "testNotice", "securityCode", "signedAt", "qrUrl", "qrImage");

    /** Variables of {@code subscription-notice} v1 (required, all already formatted text). */
    public static final Set<String> SUBSCRIPTION_NOTICE_VARIABLES = Set.of(
        "applicationName", "companyName", "heading", "message", "planName", "actionLabel", "actionLink");

    /** Detail that {@code subscription-notice} v1 shows only if it arrives. */
    public static final Set<String> SUBSCRIPTION_NOTICE_OPTIONAL = Set.of(
        "amount", "card", "declineReason", "dateLabel", "date", "supportMessage");

    /** Variables of {@code collection-reminder} v1 (required, all already formatted text). */
    public static final Set<String> COLLECTION_REMINDER_VARIABLES = Set.of(
        "applicationName", "companyName", "customerName", "message", "documents", "total", "contact");

    /** Variables that {@code collection-reminder} v1 shows only if they arrive. */
    public static final Set<String> COLLECTION_REMINDER_OPTIONAL = Set.of("issuerTaxId");

    /** The only variables that accept line breaks: they go only in the body (free text or one receivable per line). */
    static final Set<String> MULTILINE = Set.of("supportMessage", "documents");

    private static final Pattern RESOURCE = Pattern.compile("[a-z0-9]+(?:-[a-z0-9]+)*/v[1-9][0-9]{0,3}/[a-z]{2,3}/email\\.(?:html|txt)");

    /**
     * @param type            notification type that uses it
     * @param key             key (equal to {@code Notification.templateKey})
     * @param versions        available versions
     * @param languages       languages available in all its versions
     * @param defaultLanguage fallback language, included in {@code languages}
     * @param variables       required variables
     * @param optional        variables the template allows to be missing
     */
    public record Definition(NotificationType type, String key, Set<Integer> versions, Set<String> languages,
                             String defaultLanguage, Set<String> variables, Set<String> optional) {
        public Definition {
            Objects.requireNonNull(type, "type");
            // Validates the form of the key and of the default language.
            new TemplateIdentifier(key, 1, Locale.forLanguageTag(Objects.requireNonNull(defaultLanguage, "defaultLanguage")));
            versions = Set.copyOf(versions);
            languages = Set.copyOf(languages);
            variables = Set.copyOf(variables);
            optional = Set.copyOf(optional);
            if (versions.isEmpty() || languages.isEmpty() || !languages.contains(defaultLanguage) || variables.isEmpty()) {
                throw new IllegalArgumentException("incomplete template definition: " + key);
            }
        }
    }

    /** Resources and variables of a specific template (key, version and language already authorized). */
    public record ResolvedTemplate(TemplateIdentifier identifier, String htmlResource, String textResource,
                                   Set<String> variables, Set<String> optional) {}

    private final Map<NotificationType, Definition> definitions;

    public NotificationTemplateCatalog() {
        this(Map.of(
            NotificationType.COMPANY_INVITATION, new Definition(NotificationType.COMPANY_INVITATION,
                CompanyInvitationEventHandler.TEMPLATE_KEY, Set.of(1), LANGUAGES, "es", COMPANY_INVITATION_VARIABLES,
                Set.of()),
            NotificationType.INVOICE_ISSUED, new Definition(NotificationType.INVOICE_ISSUED,
                InvoiceIssuedEventHandler.TEMPLATE_KEY, Set.of(1), LANGUAGES, "es", INVOICE_ISSUED_VARIABLES,
                INVOICE_ISSUED_OPTIONAL),
            NotificationType.SUBSCRIPTION_NOTICE, new Definition(NotificationType.SUBSCRIPTION_NOTICE,
                SubscriptionNoticeEventHandler.TEMPLATE_KEY, Set.of(1), LANGUAGES, "es", SUBSCRIPTION_NOTICE_VARIABLES,
                SUBSCRIPTION_NOTICE_OPTIONAL),
            NotificationType.COLLECTION_REMINDER, new Definition(NotificationType.COLLECTION_REMINDER,
                CollectionReminderEventHandler.TEMPLATE_KEY, Set.of(1), LANGUAGES, "es", COLLECTION_REMINDER_VARIABLES,
                COLLECTION_REMINDER_OPTIONAL)));
    }

    NotificationTemplateCatalog(Map<NotificationType, Definition> definitions) {
        var copy = new EnumMap<NotificationType, Definition>(NotificationType.class);
        definitions.forEach((type, definition) -> {
            if (definition.type() != type) {
                throw new IllegalArgumentException("definition registered with another type: " + type);
            }
            copy.put(type, definition);
        });
        this.definitions = Map.copyOf(copy);
    }

    public Optional<Definition> findDefinition(NotificationType type) {
        return type == null ? Optional.empty() : Optional.ofNullable(definitions.get(type));
    }

    /**
     * Validates a notification's metadata against the catalog and returns the template to use.
     *
     * @throws NotificationRenderingException UNSUPPORTED_NOTIFICATION_TYPE, INVALID_TEMPLATE_IDENTIFIER
     * or TEMPLATE_VERSION_NOT_SUPPORTED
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
     * Location of a template's resources. It applies no fallbacks: the identifier must be authorized as is (it
     * normally comes from {@link #identify}).
     *
     * @throws NotificationRenderingException INVALID_TEMPLATE_IDENTIFIER or TEMPLATE_VERSION_NOT_SUPPORTED
     */
    public ResolvedTemplate resolve(TemplateIdentifier identifier) {
        Objects.requireNonNull(identifier, "identifier");
        Definition definition = definitions.values().stream()
            .filter(candidate -> candidate.key().equals(identifier.key()))
            .findFirst()
            .orElseThrow(() -> new NotificationRenderingException(RenderingFailure.INVALID_TEMPLATE_IDENTIFIER));
        if (!definition.versions().contains(identifier.version())) {
            throw new NotificationRenderingException(RenderingFailure.TEMPLATE_VERSION_NOT_SUPPORTED);
        }
        if (!definition.languages().contains(identifier.language())) {
            throw new NotificationRenderingException(RenderingFailure.INVALID_TEMPLATE_IDENTIFIER);
        }
        // Values from the catalog, not from the received identifier.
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
     * Checks on startup that all the catalog's resources exist in the classpath (also inside the JAR).
     *
     * @throws IllegalStateException with the name of the missing resource (never notification data)
     */
    public void verifyResources(ClassLoader classLoader) {
        for (Definition definition : definitions.values()) {
            for (int version : definition.versions()) {
                for (String language : definition.languages()) {
                    ResolvedTemplate resolvedTemplate =
                        resolve(new TemplateIdentifier(definition.key(), version, Locale.forLanguageTag(language)));
                    for (String resource : new String[] {resolvedTemplate.htmlResource(),
                        resolvedTemplate.textResource()}) {
                        if (classLoader.getResource(ROOT + resource) == null) {
                            throw new IllegalStateException("Missing template " + ROOT + resource);
                        }
                    }
                }
            }
        }
    }
}
