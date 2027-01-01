package com.sanigest.notification.templates.renderer;

import com.sanigest.notification.config.properties.NotificationTemplateProperties;
import com.sanigest.notification.dtos.NotificationDeliveryData;
import com.sanigest.notification.dtos.RenderedEmail;
import com.sanigest.notification.dtos.TemplateIdentifier;
import com.sanigest.notification.enums.failure.RenderingFailure;
import com.sanigest.notification.enums.type.NotificationChannel;
import com.sanigest.notification.enums.type.NotificationType;
import com.sanigest.notification.exceptions.NotificationRenderingException;
import com.sanigest.notification.messaging.validation.InvoiceIssuedEventValidator;
import com.sanigest.notification.metrics.RenderingMetrics;
import com.sanigest.notification.policy.EmailSubjectPolicy;
import com.sanigest.notification.policy.RecipientPolicy;
import com.sanigest.notification.templates.NotificationTemplateCatalog;
import com.sanigest.notification.templates.NotificationTemplateEngine;
import com.sanigest.notification.utils.image.QrCode;
import com.sanigest.notification.utils.text.EmailTexts;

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
            metrics.recordSuccess(NotificationType.INVOICE_ISSUED.name(), email.template().key(),
                email.template().version(),
                Duration.ofNanos(System.nanoTime() - start));
            return email;
        } catch (NotificationRenderingException exception) {
            metrics.recordFailure(NotificationType.INVOICE_ISSUED.name(), exception.failure(),
                Duration.ofNanos(System.nanoTime() - start));
            log.warn("Invoice email not prepared: notificationId={}, reason={}", notification.notificationId(),
                exception.failure());
            throw exception;
        }
    }

    private RenderedEmail doRender(NotificationDeliveryData delivery, UUID claimId) {
        if (delivery.type() != NotificationType.INVOICE_ISSUED) {
            throw renderingFailure(RenderingFailure.UNSUPPORTED_NOTIFICATION_TYPE);
        }
        if (delivery.channel() != NotificationChannel.EMAIL) {
            throw renderingFailure(RenderingFailure.UNSUPPORTED_NOTIFICATION_CHANNEL);
        }
        requireEligible(delivery, claimId);
        JsonNode data = read(delivery, InvoiceIssuedEventValidator.SOURCE_SERVICE);
        TemplateIdentifier template = catalog.identify(delivery.type(), delivery.templateKey(),
            delivery.templateVersion(), resolveLocale(data, properties));
        var texts = EmailTexts.of(template);
        Map<String, Object> variables = buildVariables(delivery, data, texts, properties.zone());
        String subject = EmailSubjectPolicy.requireSafe(
            texts.text("invoice.subject", Map.of("number", (String) variables.get("invoiceNumber"),
                "company", (String) variables.get("companyName"))));
        String html = templates.renderHtml(template, variables);
        String text = templates.renderText(template, variables);
        String qrUrl = (String) variables.get("qrUrl");
        return new RenderedEmail(delivery.notificationId(), template, delivery.recipient(), subject, html, text,
            qrUrl == null ? null : new RenderedEmail.InlineImage(QR_CONTENT_ID, QrCode.toPng(qrUrl)));
    }

    /** Variables of {@code invoice-issued} v1 from the snapshot, already formatted. */
    private static Map<String, Object> buildVariables(NotificationDeliveryData delivery, JsonNode recipient,
        EmailTexts texts, ZoneId zone) {
        String invoiceId = requireText(recipient, "invoiceId");
        JsonNode companyId = recipient.get("companyId");
        boolean consistent = invoiceId.equals(delivery.referenceId())
            && companyId != null && companyId.isIntegralNumber() && companyId.canConvertToLong()
            && Objects.equals(companyId.longValue(), delivery.companyId())
            && recipientMatches(requireText(recipient, "recipientEmail"), delivery.recipient());
        if (!consistent) {
            throw renderingFailure(RenderingFailure.INVALID_TEMPLATE_DATA);
        }
        String companyName = safeName(requireText(recipient, "companyName"));
        String number = requireText(recipient, "number");
        String ncf = optionalText(recipient, "ncf");
        String companyEmail = optionalText(recipient, "companyEmail");
        String footer = optionalText(recipient, "invoiceFooter");
        String dueDate = optionalText(recipient, "dueDate");
        boolean credit = "CREDIT".equals(requireText(recipient, "paymentCondition"));

        var dates = texts.format("date");
        var values = new HashMap<String, Object>();
        values.put("applicationName", CompanyInvitationEmailRenderer.APPLICATION_NAME);
        values.put("companyName", companyName);
        values.put("customerName", safeName(requireText(recipient, "customerName")));
        values.put("invoiceNumber", safeName(number));
        JsonNode electronic = recipient.get("electronic");
        values.put("fiscalReceipt", ncf == null ? texts.text("invoice.noReceipt")
            : (electronic == null ? "NCF " : "e-NCF ") + ncf);
        values.put("issueDate", dates.format(parseDate(requireText(recipient, "issueDate"))));
        values.put("paymentTerms", !credit ? texts.text("invoice.cash")
            : dueDate == null ? texts.text("invoice.credit")
            : texts.text("invoice.creditUntil", Map.of("date", dates.format(parseDate(dueDate)))));
        values.put("subtotal", formatMoney(requireText(recipient, "subtotal")));
        values.put("discount", formatMoney(requireText(recipient, "discount")));
        values.put("itbis", formatMoney(requireText(recipient, "itbis")));
        String addedTaxes = optionalText(recipient, "addedTaxes");
        if (addedTaxes != null) values.put("addedTaxes", formatMoney(addedTaxes));
        values.put("total", formatMoney(requireText(recipient, "total")));
        values.put("contact", companyEmail == null
            ? texts.text("invoice.contact", Map.of("company", companyName))
            : texts.text("invoice.contactEmail", Map.of("email", companyEmail)));
        values.put("footer", footer == null ? texts.text("invoice.footer") : footer);
        String companyTaxId = optionalText(recipient, "companyTaxId");
        if (companyTaxId != null) values.put("issuerTaxId", taxId(companyTaxId));
        if (electronic != null) putSeal(values, electronic, texts, zone);
        return values;
    }

    /** What is missing from the stamp is not shown. */
    private static void putSeal(Map<String, Object> value, JsonNode electronic, EmailTexts texts, ZoneId zone) {
        if (electronic.path("simulated").asBoolean(false)) value.put("testNotice", texts.text("invoice.test"));
        String code = optionalText(electronic, "securityCode");
        if (code != null) value.put("securityCode", code);
        String signedAt = optionalText(electronic, "signedAt");
        if (signedAt != null) {
            try {
                value.put("signedAt", SIGNED_AT.format(Instant.parse(signedAt).atZone(zone)));
            } catch (DateTimeParseException exception) {
                throw renderingFailure(RenderingFailure.INVALID_TEMPLATE_DATA);
            }
        }
        String qrUrl = optionalText(electronic, "qrUrl");
        if (qrUrl != null) {
            value.put("qrUrl", qrUrl);
            value.put("qrImage", "cid:" + QR_CONTENT_ID);
        }
    }

    /** {@code RNC 131-00000-9} or {@code Cédula 001-0000000-1}, as on the printed invoice. */
    static String taxId(String digits) {
        int last = digits.length() - 1;
        return (digits.length() == 11 ? "Cédula " : "RNC ") + digits.substring(0, 3) + "-" + digits.substring(3, last)
            + "-" + digits.charAt(last);
    }

    /** That of the event; the events from before {@code data.language} do not carry it: the default one. */
    static Locale resolveLocale(JsonNode data, NotificationTemplateProperties properties) {
        String language = optionalText(data, "language");
        return language == null ? properties.locale() : Locale.forLanguageTag(language);
    }

    static JsonNode read(NotificationDeliveryData delivery, String sourceService) {
        if (delivery.templateData() == null || !sourceService.equals(delivery.sourceService())) {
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
        return recipient;
    }

    static void requireEligible(NotificationDeliveryData delivery, UUID claimId) {
        boolean allowed = delivery.status() != null && switch (delivery.status()) {
            case PENDING -> claimId == null;
            case PROCESSING -> claimId != null && claimId.equals(delivery.claimId());
            case SENT, FAILED, CANCELLED, EXPIRED, DELIVERY_UNKNOWN -> false;
        };
        if (!allowed) {
            throw renderingFailure(RenderingFailure.NOTIFICATION_NOT_ELIGIBLE);
        }
    }

    static boolean recipientMatches(String snapshotRecipient, String notificationRecipient) {
        try {
            String normalized = RecipientPolicy.normalize(NotificationChannel.EMAIL, notificationRecipient);
            return normalized.equals(notificationRecipient)
                && RecipientPolicy.normalize(NotificationChannel.EMAIL, snapshotRecipient).equals(normalized);
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    /** Name suitable for the subject and the body: without control characters or sequences the subject rejects. */
    static String safeName(String value) {
        String stripped = value.strip();
        if (stripped.isEmpty() || CONTROL.matcher(stripped).find() || !EmailSubjectPolicy.isSafeFragment(stripped)) {
            throw renderingFailure(RenderingFailure.INVALID_TEMPLATE_DATA);
        }
        return stripped;
    }

    static String requireText(JsonNode parent, String name) {
        JsonNode node = parent.get(name);
        if (node == null || !node.isString() || node.stringValue().isBlank()) {
            throw renderingFailure(RenderingFailure.INVALID_TEMPLATE_DATA);
        }
        return node.stringValue();
    }

    static String optionalText(JsonNode parent, String name) {
        JsonNode node = parent.get(name);
        return node == null || node.isNull() ? null : requireText(parent, name);
    }

    private static LocalDate parseDate(String text) {
        try {
            return LocalDate.parse(text);
        } catch (DateTimeParseException exception) {
            throw renderingFailure(RenderingFailure.INVALID_TEMPLATE_DATA);
        }
    }

    /** {@code 1234.5} → {@code RD$ 1,234.50}: fixed separators, as on the printed invoice. */
    static String formatMoney(String amount) {
        BigDecimal value;
        try {
            value = new BigDecimal(amount);
        } catch (NumberFormatException exception) {
            throw renderingFailure(RenderingFailure.INVALID_TEMPLATE_DATA);
        }
        var format = new DecimalFormat("#,##0.00", DecimalFormatSymbols.getInstance(Locale.US));
        return CURRENCY + " " + format.format(value);
    }

    static NotificationRenderingException renderingFailure(RenderingFailure failure) {
        return new NotificationRenderingException(failure);
    }
}
