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
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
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
 * Prepares the email of an issued invoice (INVOICE_ISSUED by EMAIL) from the event's stored snapshot. <b>It does not
 * send</b> or change statuses. There are no secrets: the email is a summary of the invoice, with the DGII's stamp if it is
 * electronic.
 * <p>
 * It validates the snapshot (and its consistency with the notification) before rendering. The logs only carry
 * notificationId, template and reason.
 */
@Component
public class InvoiceIssuedEmailRenderer implements NotificationRenderer {

    private static final Logger log = LoggerFactory.getLogger(InvoiceIssuedEmailRenderer.class);

    static final String CURRENCY = "RD$";
    static final String QR_CONTENT_ID = "qr-dgii";
    private static final DateTimeFormatter SIGNED_AT = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss");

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
            log.warn("Invoice email not prepared: notificationId={}, reason={}", notification.notificationId(),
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
        JsonNode data = read(n, InvoiceIssuedEventValidator.SOURCE_SERVICE);
        TemplateIdentifier template = catalog.identify(n.type(), n.templateKey(), n.templateVersion(), locale(data, properties));
        var texts = EmailTexts.of(template);
        Map<String, Object> variables = variables(n, data, texts, properties.zone());
        String subject = EmailSubjectPolicy.requireSafe(
            texts.text("invoice.subject", Map.of("number", (String) variables.get("invoiceNumber"),
                "company", (String) variables.get("companyName"))));
        String html = templates.renderHtml(template, variables);
        String text = templates.renderText(template, variables);
        String qrUrl = (String) variables.get("qrUrl");
        return new RenderedEmail(n.notificationId(), template, n.recipient(), subject, html, text,
            qrUrl == null ? null : new RenderedEmail.InlineImage(QR_CONTENT_ID, QrCode.png(qrUrl)));
    }

    /** Variables of {@code invoice-issued} v1 from the snapshot, already formatted. */
    private static Map<String, Object> variables(NotificationDeliveryData n, JsonNode t, EmailTexts texts, ZoneId zone) {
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

        var dates = texts.format("date");
        var v = new HashMap<String, Object>();
        v.put("applicationName", CompanyInvitationEmailRenderer.APPLICATION_NAME);
        v.put("companyName", companyName);
        v.put("customerName", safeName(text(t, "customerName")));
        v.put("invoiceNumber", safeName(number));
        JsonNode electronic = t.get("electronic");
        v.put("fiscalReceipt", ncf == null ? texts.text("invoice.noReceipt") : (electronic == null ? "NCF " : "e-NCF ") + ncf);
        v.put("issueDate", dates.format(date(text(t, "issueDate"))));
        v.put("paymentTerms", !credit ? texts.text("invoice.cash")
            : dueDate == null ? texts.text("invoice.credit")
            : texts.text("invoice.creditUntil", Map.of("date", dates.format(date(dueDate)))));
        v.put("subtotal", money(text(t, "subtotal")));
        v.put("discount", money(text(t, "discount")));
        v.put("itbis", money(text(t, "itbis")));
        String addedTaxes = optional(t, "addedTaxes");
        if (addedTaxes != null) v.put("addedTaxes", money(addedTaxes));
        v.put("total", money(text(t, "total")));
        v.put("contact", companyEmail == null
            ? texts.text("invoice.contact", Map.of("company", companyName))
            : texts.text("invoice.contactEmail", Map.of("email", companyEmail)));
        v.put("footer", footer == null ? texts.text("invoice.footer") : footer);
        String companyTaxId = optional(t, "companyTaxId");
        if (companyTaxId != null) v.put("issuerTaxId", taxId(companyTaxId));
        if (electronic != null) putSeal(v, electronic, texts, zone);
        return v;
    }

    /** What is missing from the stamp is not shown. */
    private static void putSeal(Map<String, Object> v, JsonNode electronic, EmailTexts texts, ZoneId zone) {
        if (electronic.path("simulated").asBoolean(false)) v.put("testNotice", texts.text("invoice.test"));
        String code = optional(electronic, "securityCode");
        if (code != null) v.put("securityCode", code);
        String signedAt = optional(electronic, "signedAt");
        if (signedAt != null) {
            try {
                v.put("signedAt", SIGNED_AT.format(Instant.parse(signedAt).atZone(zone)));
            } catch (DateTimeParseException e) {
                throw failure(RenderingFailure.INVALID_TEMPLATE_DATA);
            }
        }
        String qrUrl = optional(electronic, "qrUrl");
        if (qrUrl != null) {
            v.put("qrUrl", qrUrl);
            v.put("qrImage", "cid:" + QR_CONTENT_ID);
        }
    }

    /** {@code RNC 131-00000-9} or {@code Cédula 001-0000000-1}, as on the printed invoice. */
    static String taxId(String digits) {
        int last = digits.length() - 1;
        return (digits.length() == 11 ? "Cédula " : "RNC ") + digits.substring(0, 3) + "-" + digits.substring(3, last)
            + "-" + digits.charAt(last);
    }

    /** That of the event; the events from before {@code data.language} do not carry it: the default one. */
    static Locale locale(JsonNode data, NotificationTemplateProperties properties) {
        String language = optional(data, "language");
        return language == null ? properties.locale() : Locale.forLanguageTag(language);
    }

    static JsonNode read(NotificationDeliveryData n, String sourceService) {
        if (n.templateData() == null || !sourceService.equals(n.sourceService())) {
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

    static void requireEligible(NotificationDeliveryData n, UUID claimId) {
        boolean allowed = n.status() != null && switch (n.status()) {
            case PENDING -> claimId == null;
            case PROCESSING -> claimId != null && claimId.equals(n.claimId());
            case SENT, FAILED, CANCELLED, EXPIRED, DELIVERY_UNKNOWN -> false;
        };
        if (!allowed) {
            throw failure(RenderingFailure.NOTIFICATION_NOT_ELIGIBLE);
        }
    }

    static boolean recipientMatches(String snapshotRecipient, String notificationRecipient) {
        try {
            String normalized = RecipientPolicy.normalize(NotificationChannel.EMAIL, notificationRecipient);
            return normalized.equals(notificationRecipient)
                && RecipientPolicy.normalize(NotificationChannel.EMAIL, snapshotRecipient).equals(normalized);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** Name suitable for the subject and the body: without control characters or sequences the subject rejects. */
    static String safeName(String value) {
        String stripped = value.strip();
        if (stripped.isEmpty() || CONTROL.matcher(stripped).find() || !EmailSubjectPolicy.isSafeFragment(stripped)) {
            throw failure(RenderingFailure.INVALID_TEMPLATE_DATA);
        }
        return stripped;
    }

    static String text(JsonNode parent, String name) {
        JsonNode node = parent.get(name);
        if (node == null || !node.isString() || node.stringValue().isBlank()) {
            throw failure(RenderingFailure.INVALID_TEMPLATE_DATA);
        }
        return node.stringValue();
    }

    static String optional(JsonNode parent, String name) {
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

    /** {@code 1234.5} → {@code RD$ 1,234.50}: fixed separators, as on the printed invoice. */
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

    static NotificationRenderingException failure(RenderingFailure failure) {
        return new NotificationRenderingException(failure);
    }
}
