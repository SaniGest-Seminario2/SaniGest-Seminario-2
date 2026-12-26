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
 * Prepara el recordatorio de cobro (COLLECTION_REMINDER por EMAIL) a partir del snapshot guardado. Las respuestas del
 * cliente van al correo de la empresa. No envía ni cambia estados, y los logs no llevan datos del cliente.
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
            log.warn("Recordatorio de cobro no preparado: notificationId={}, reason={}", notification.notificationId(),
                e.failure());
            throw e;
        }
    }

    private RenderedEmail doRender(NotificationDeliveryData n, UUID claimId) {
        requireEligible(n, claimId);
        TemplateIdentifier template = catalog.identify(n.type(), n.templateKey(), n.templateVersion(), properties.locale());
        JsonNode t = read(n, CollectionReminderEventValidator.SOURCE_SERVICE);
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
            lines.add(text(document, "number") + " · " + (late ? "venció" : "vence") + " el " + DATE.format(due) + " · "
                + money(text(document, "balance")));
        }

        Map<String, Object> v = new HashMap<>();
        v.put("applicationName", CompanyInvitationEmailRenderer.APPLICATION_NAME);
        v.put("companyName", company);
        v.put("customerName", safeName(text(t, "customerName")));
        v.put("message", message(company, lines.size(), overdue));
        v.put("documents", String.join("\n", lines));
        v.put("total", money(text(t, "total")));
        v.put("contact", replyTo == null
            ? "Si ya realizó el pago o tiene alguna consulta, comuníquese con " + company + "."
            : "Si ya realizó el pago o tiene alguna consulta, responda a este correo o escriba a " + replyTo + ".");
        String taxId = optional(t, "companyTaxId");
        if (taxId != null) v.put("issuerTaxId", taxId(taxId));

        return new RenderedEmail(n.notificationId(), template, n.recipient(),
            EmailSubjectPolicy.requireSafe("Recordatorio de pago de " + company), templates.renderHtml(template, v),
            templates.renderText(template, v), null, replyTo);
    }

    private static String message(String company, int documents, int overdue) {
        if (documents == 1) {
            return company + " le recuerda que tiene un pago " + (overdue == 1 ? "vencido." : "pendiente.");
        }
        return company + " le recuerda que tiene " + documents + " pagos " + (overdue == documents ? "vencidos." : "pendientes.");
    }

    private static LocalDate date(String text) {
        try {
            return LocalDate.parse(text);
        } catch (DateTimeParseException e) {
            throw failure(RenderingFailure.INVALID_TEMPLATE_DATA);
        }
    }
}
