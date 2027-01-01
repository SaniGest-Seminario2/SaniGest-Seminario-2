package com.sanigest.notification.templates.renderer;

import static com.sanigest.notification.templates.renderer.InvoiceIssuedEmailRenderer.*;

import com.sanigest.notification.config.properties.NotificationTemplateProperties;
import com.sanigest.notification.dtos.NotificationDeliveryData;
import com.sanigest.notification.dtos.RenderedEmail;
import com.sanigest.notification.dtos.TemplateIdentifier;
import com.sanigest.notification.enums.failure.RenderingFailure;
import com.sanigest.notification.enums.type.NotificationChannel;
import com.sanigest.notification.enums.type.NotificationType;
import com.sanigest.notification.exceptions.NotificationRenderingException;
import com.sanigest.notification.messaging.validation.CollectionReminderEventValidator;
import com.sanigest.notification.metrics.RenderingMetrics;
import com.sanigest.notification.policy.EmailSubjectPolicy;
import com.sanigest.notification.policy.RecipientPolicy;
import com.sanigest.notification.templates.NotificationTemplateCatalog;
import com.sanigest.notification.templates.NotificationTemplateEngine;
import com.sanigest.notification.utils.text.EmailTexts;

import java.time.Duration;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import tools.jackson.databind.JsonNode;

/**
 * Prepares the payment reminder (COLLECTION_REMINDER by EMAIL) from the stored snapshot. The customer's replies go to
 * the company's email. It neither sends nor changes statuses, and the logs carry no customer data.
 */
@Component
public class CollectionReminderEmailRenderer implements NotificationRenderer {

    private static final Logger log = LoggerFactory.getLogger(CollectionReminderEmailRenderer.class);
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private final NotificationTemplateEngine templates;
    private final NotificationTemplateCatalog catalog;
    private final NotificationTemplateProperties properties;
    private final RenderingMetrics metrics;

    public CollectionReminderEmailRenderer(NotificationTemplateEngine templates, NotificationTemplateCatalog catalog,
                                           NotificationTemplateProperties properties, RenderingMetrics metrics) {
        this.templates = templates;
        this.catalog = catalog;
        this.properties = properties;
        this.metrics = metrics;
    }

    @Override
    public NotificationType supportedType() {
        return NotificationType.COLLECTION_REMINDER;
    }

    @Override
    public NotificationChannel supportedChannel() {
        return NotificationChannel.EMAIL;
    }

    @Override
    public RenderedEmail render(NotificationDeliveryData notification, UUID claimId) {
        long start = System.nanoTime();
        try {
            RenderedEmail email = doRender(notification, claimId);
            metrics.recordSuccess(supportedType().name(), email.template().key(), email.template().version(),
                Duration.ofNanos(System.nanoTime() - start));
            return email;
        } catch (NotificationRenderingException exception) {
            metrics.recordFailure(supportedType().name(), exception.failure(),
                Duration.ofNanos(System.nanoTime() - start));
            log.warn("Collection reminder not prepared: notificationId={}, reason={}", notification.notificationId(),
                exception.failure());
            throw exception;
        }
    }

    private RenderedEmail doRender(NotificationDeliveryData delivery, UUID claimId) {
        requireEligible(delivery, claimId);
        JsonNode recipient = read(delivery, CollectionReminderEventValidator.SOURCE_SERVICE);
        TemplateIdentifier template = catalog.identify(delivery.type(), delivery.templateKey(),
            delivery.templateVersion(), resolveLocale(recipient, properties));
        var texts = EmailTexts.of(template);
        if (!requireText(recipient, "invoiceId")
            .equals(delivery.referenceId())
            || !recipientMatches(requireText(recipient, "recipientEmail"), delivery.recipient())) {
            throw renderingFailure(RenderingFailure.INVALID_TEMPLATE_DATA);
        }
        String company = safeName(requireText(recipient, "companyName"));
        String companyEmail = optionalText(recipient, "companyEmail");
        String replyTo = companyEmail == null ? null : RecipientPolicy.normalize(NotificationChannel.EMAIL, companyEmail);
        LocalDate sentOn = parseDate(requireText(recipient, "sentOn"));

        var lines = new ArrayList<String>();
        int overdue = 0;
        for (JsonNode document : recipient.path("documents")) {
            LocalDate due = parseDate(requireText(document, "dueDate"));
            boolean late = due.isBefore(sentOn);
            if (late) overdue++;
            lines.add(texts.text(late ? "reminder.documentOverdue" : "reminder.documentDue", Map.of(
                "number", requireText(document, "number"), "date", DATE.format(due), "balance",
                formatMoney(requireText(document, "balance")))));
        }

        Map<String, Object> value = new HashMap<>();
        value.put("applicationName", CompanyInvitationEmailRenderer.APPLICATION_NAME);
        value.put("companyName", company);
        value.put("customerName", safeName(requireText(recipient, "customerName")));
        value.put("message", messageFor(texts, company, lines.size(), overdue));
        value.put("documents", String.join("\n", lines));
        value.put("total", formatMoney(requireText(recipient, "total")));
        value.put("contact", replyTo == null
            ? texts.text("reminder.contact", Map.of("company", company))
            : texts.text("reminder.contactEmail", Map.of("email", replyTo)));
        String taxId = optionalText(recipient, "companyTaxId");
        if (taxId != null) value.put("issuerTaxId", taxId(taxId));

        return new RenderedEmail(delivery.notificationId(), template, delivery.recipient(),
            EmailSubjectPolicy.requireSafe(texts.text("reminder.subject", Map.of("company", company))),
            templates.renderHtml(template, value),
            templates.renderText(template, value), null, replyTo);
    }

    private static String messageFor(EmailTexts texts, String company, int documents, int overdue) {
        boolean allOverdue = overdue == documents;
        if (documents == 1) {
            return texts.text(allOverdue ? "reminder.oneOverdue" : "reminder.onePending", Map.of("company", company));
        }
        return texts.text(allOverdue ? "reminder.overdue" : "reminder.pending",
            Map.of("company", company, "count", Integer.toString(documents)));
    }

    private static LocalDate parseDate(String text) {
        try {
            return LocalDate.parse(text);
        } catch (DateTimeParseException exception) {
            throw renderingFailure(RenderingFailure.INVALID_TEMPLATE_DATA);
        }
    }
}
