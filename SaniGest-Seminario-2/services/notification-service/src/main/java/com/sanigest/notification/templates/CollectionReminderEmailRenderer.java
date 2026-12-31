package com.sanigest.notification.templates;

import static com.sanigest.notification.templates.InvoiceIssuedEmailRenderer.*;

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
import com.sanigest.notification.validation.CollectionReminderEventValidator;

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
            metrics.success(supportedType().name(), email.template().key(), email.template().version(),
                Duration.ofNanos(System.nanoTime() - start));
            return email;
        } catch (NotificationRenderingException e) {
            metrics.failure(supportedType().name(), e.failure(), Duration.ofNanos(System.nanoTime() - start));
            log.warn("Collection reminder not prepared: notificationId={}, reason={}", notification.notificationId(),
                e.failure());
            throw e;
        }
    }

    private RenderedEmail doRender(NotificationDeliveryData n, UUID claimId) {
        requireEligible(n, claimId);
        JsonNode t = read(n, CollectionReminderEventValidator.SOURCE_SERVICE);
        TemplateIdentifier template = catalog.identify(n.type(), n.templateKey(), n.templateVersion(), locale(t, properties));
        var texts = EmailTexts.of(template);
        if (!text(t, "invoiceId").equals(n.referenceId()) || !recipientMatches(text(t, "recipientEmail"), n.recipient())) {
            throw failure(RenderingFailure.INVALID_TEMPLATE_DATA);
        }
        String company = safeName(text(t, "companyName"));
        String companyEmail = optional(t, "companyEmail");
        String replyTo = companyEmail == null ? null : RecipientPolicy.normalize(NotificationChannel.EMAIL, companyEmail);
        LocalDate sentOn = date(text(t, "sentOn"));

        var lines = new ArrayList<String>();
        int overdue = 0;
        for (JsonNode document : t.path("documents")) {
            LocalDate due = date(text(document, "dueDate"));
            boolean late = due.isBefore(sentOn);
            if (late) overdue++;
            lines.add(texts.text(late ? "reminder.documentOverdue" : "reminder.documentDue", Map.of(
                "number", text(document, "number"), "date", DATE.format(due), "balance", money(text(document, "balance")))));
        }

        Map<String, Object> v = new HashMap<>();
        v.put("applicationName", CompanyInvitationEmailRenderer.APPLICATION_NAME);
        v.put("companyName", company);
        v.put("customerName", safeName(text(t, "customerName")));
        v.put("message", message(texts, company, lines.size(), overdue));
        v.put("documents", String.join("\n", lines));
        v.put("total", money(text(t, "total")));
        v.put("contact", replyTo == null
            ? texts.text("reminder.contact", Map.of("company", company))
            : texts.text("reminder.contactEmail", Map.of("email", replyTo)));
        String taxId = optional(t, "companyTaxId");
        if (taxId != null) v.put("issuerTaxId", taxId(taxId));

        return new RenderedEmail(n.notificationId(), template, n.recipient(),
            EmailSubjectPolicy.requireSafe(texts.text("reminder.subject", Map.of("company", company))), templates.renderHtml(template, v),
            templates.renderText(template, v), null, replyTo);
    }

    private static String message(EmailTexts texts, String company, int documents, int overdue) {
        boolean allOverdue = overdue == documents;
        if (documents == 1) {
            return texts.text(allOverdue ? "reminder.oneOverdue" : "reminder.onePending", Map.of("company", company));
        }
        return texts.text(allOverdue ? "reminder.overdue" : "reminder.pending",
            Map.of("company", company, "count", Integer.toString(documents)));
    }

    private static LocalDate date(String text) {
        try {
            return LocalDate.parse(text);
        } catch (DateTimeParseException e) {
            throw failure(RenderingFailure.INVALID_TEMPLATE_DATA);
        }
    }
}
