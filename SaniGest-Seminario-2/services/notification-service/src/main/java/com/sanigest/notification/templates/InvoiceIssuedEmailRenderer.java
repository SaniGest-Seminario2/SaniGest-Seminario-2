package com.sanigest.notification.templates;

import com.sanigest.notification.config.NotificationTemplateProperties;
import com.sanigest.notification.dtos.NotificationDeliveryData;
import com.sanigest.notification.dtos.RenderedEmail;
import com.sanigest.notification.dtos.TemplateIdentifier;
import com.sanigest.notification.enums.NotificationChannel;
import com.sanigest.notification.enums.NotificationType;
import com.sanigest.notification.enums.RenderingFailure;
import com.sanigest.notification.exceptions.NotificationRenderingException;
import com.sanigest.notification.metrics.RenderingMetrics;
import com.sanigest.notification.policy.EmailSubjectPolicy;
import com.sanigest.notification.policy.RecipientPolicy;
import com.sanigest.notification.validation.InvoiceIssuedEventValidator;

import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.Duration;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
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
 * Prepara el correo de una factura emitida (INVOICE_ISSUED por EMAIL) a partir del snapshot guardado del evento.
 * <b>No envía</b> ni cambia estados. No hay enlaces ni secretos: el correo es un resumen de la factura.
 * <p>
 * Valida el snapshot (y su consistencia con la notificación) antes de renderizar. Los logs solo llevan
 * notificationId, plantilla y motivo.
 */
@Component
public class InvoiceIssuedEmailRenderer implements NotificationRenderer {

    private static final Logger log = LoggerFactory.getLogger(InvoiceIssuedEmailRenderer.class);

    static final String DEFAULT_FOOTER = "Gracias por su preferencia.";
    static final String CURRENCY = "RD$";

    private static final Pattern CONTROL = Pattern.compile("\\p{Cntrl}");
    private static final JsonMapper JSON = JsonMapper.builder()
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .build();

    private final NotificationTemplateEngine templates;
    private final NotificationTemplateCatalog catalog;
    private final NotificationTemplateProperties properties;
    private final RenderingMetrics metrics;

    public InvoiceIssuedEmailRenderer(NotificationTemplateEngine templates, NotificationTemplateCatalog catalog,
                                      NotificationTemplateProperties properties, RenderingMetrics metrics) {
        this.templates = Objects.requireNonNull(templates, "templates");
        this.catalog = Objects.requireNonNull(catalog, "catalog");
        this.properties = Objects.requireNonNull(properties, "properties");
        this.metrics = Objects.requireNonNull(metrics, "metrics");
    }

    @Override
    public NotificationType supportedType() {
        return NotificationType.INVOICE_ISSUED;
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
            metrics.success(NotificationType.INVOICE_ISSUED.name(), email.template().key(), email.template().version(),
                Duration.ofNanos(System.nanoTime() - start));
            return email;
        } catch (NotificationRenderingException e) {
            metrics.failure(NotificationType.INVOICE_ISSUED.name(), e.failure(), Duration.ofNanos(System.nanoTime() - start));
            log.warn("Correo de factura no preparado: notificationId={}, reason={}", notification.notificationId(),
                e.failure());
            throw e;
        }
    }

    private RenderedEmail doRender(NotificationDeliveryData n, UUID claimId) {
        if (n.type() != NotificationType.INVOICE_ISSUED) {
            throw failure(RenderingFailure.UNSUPPORTED_NOTIFICATION_TYPE);
        }
        if (n.channel() != NotificationChannel.EMAIL) {
            throw failure(RenderingFailure.UNSUPPORTED_NOTIFICATION_CHANNEL);
        }
        requireEligible(n, claimId);
        TemplateIdentifier template = catalog.identify(n.type(), n.templateKey(), n.templateVersion(), properties.locale());
        Map<String, Object> variables = variables(n, template.locale());
        String subject = EmailSubjectPolicy.requireSafe(
            "Factura " + variables.get("invoiceNumber") + " de " + variables.get("companyName"));
        String html = templates.renderHtml(template, variables);
        String text = templates.renderText(template, variables);
        return new RenderedEmail(n.notificationId(), template, n.recipient(), subject, html, text);
    }

    /** Variables de {@code invoice-issued} v1 desde el snapshot, ya formateadas. */
    static Map<String, Object> variables(NotificationDeliveryData n, Locale locale) {
        JsonNode t = read(n);
        String invoiceId = text(t, "invoiceId");
        JsonNode companyId = t.get("companyId");
        boolean consistent = invoiceId.equals(n.referenceId())
            && companyId != null && companyId.isIntegralNumber() && companyId.canConvertToLong()
            && Objects.equals(companyId.longValue(), n.companyId())
            && recipientMatches(text(t, "recipientEmail"), n.recipient());
        if (!consistent) {
            throw failure(RenderingFailure.INVALID_TEMPLATE_DATA);
        }
        String companyName = safeName(text(t, "companyName"));
        String number = text(t, "number");
        String ncf = optional(t, "ncf");
        String companyEmail = optional(t, "companyEmail");
        String footer = optional(t, "invoiceFooter");
        String dueDate = optional(t, "dueDate");
        boolean credit = "CREDIT".equals(text(t, "paymentCondition"));

        var dates = DateTimeFormatter.ofPattern("d 'de' MMMM 'de' yyyy", locale);
        var v = new HashMap<String, Object>();
        v.put("applicationName", CompanyInvitationEmailRenderer.APPLICATION_NAME);
        v.put("companyName", companyName);
        v.put("customerName", safeName(text(t, "customerName")));
        v.put("invoiceNumber", safeName(number));
        v.put("fiscalReceipt", ncf == null ? "Sin comprobante fiscal" : "NCF " + ncf);
        v.put("issueDate", dates.format(date(text(t, "issueDate"))));
        v.put("paymentTerms", !credit ? "Contado"
            : dueDate == null ? "Crédito" : "Crédito, vence el " + dates.format(date(dueDate)));
        v.put("subtotal", money(text(t, "subtotal")));
        v.put("discount", money(text(t, "discount")));
        v.put("itbis", money(text(t, "itbis")));
        v.put("total", money(text(t, "total")));
        v.put("contact", companyEmail == null
            ? "Si tiene alguna consulta sobre esta factura, comuníquese con " + companyName + "."
            : "Si tiene alguna consulta sobre esta factura, escriba a " + companyEmail + ".");
        v.put("footer", footer == null ? DEFAULT_FOOTER : footer);
        return v;
    }

    private static JsonNode read(NotificationDeliveryData n) {
        if (n.templateData() == null || !InvoiceIssuedEventValidator.SOURCE_SERVICE.equals(n.sourceService())) {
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
        return t;
    }

    private static void requireEligible(NotificationDeliveryData n, UUID claimId) {
        boolean allowed = n.status() != null && switch (n.status()) {
            case PENDING -> claimId == null;
            case PROCESSING -> claimId != null && claimId.equals(n.claimId());
            case SENT, FAILED, CANCELLED, EXPIRED, DELIVERY_UNKNOWN -> false;
        };
        if (!allowed) {
            throw failure(RenderingFailure.NOTIFICATION_NOT_ELIGIBLE);
        }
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

    /** Nombre apto para el asunto y el cuerpo: sin caracteres de control ni secuencias que el asunto rechaza. */
    private static String safeName(String value) {
        String stripped = value.strip();
        if (stripped.isEmpty() || CONTROL.matcher(stripped).find() || !EmailSubjectPolicy.isSafeFragment(stripped)) {
            throw failure(RenderingFailure.INVALID_TEMPLATE_DATA);
        }
        return stripped;
    }

    private static String text(JsonNode parent, String name) {
        JsonNode node = parent.get(name);
        if (node == null || !node.isString() || node.stringValue().isBlank()) {
            throw failure(RenderingFailure.INVALID_TEMPLATE_DATA);
        }
        return node.stringValue();
    }

    private static String optional(JsonNode parent, String name) {
        JsonNode node = parent.get(name);
        return node == null || node.isNull() ? null : text(parent, name);
    }

    private static LocalDate date(String text) {
        try {
            return LocalDate.parse(text);
        } catch (DateTimeParseException e) {
            throw failure(RenderingFailure.INVALID_TEMPLATE_DATA);
        }
    }

    /** {@code 1234.5} → {@code RD$ 1,234.50}: separadores fijos, como en la factura impresa. */
    static String money(String amount) {
        BigDecimal value;
        try {
            value = new BigDecimal(amount);
        } catch (NumberFormatException e) {
            throw failure(RenderingFailure.INVALID_TEMPLATE_DATA);
        }
        var format = new DecimalFormat("#,##0.00", DecimalFormatSymbols.getInstance(Locale.US));
        return CURRENCY + " " + format.format(value);
    }

    private static NotificationRenderingException failure(RenderingFailure failure) {
        return new NotificationRenderingException(failure);
    }
}
