package com.sanigest.notification.templates;

import static com.sanigest.notification.templates.InvoiceIssuedEmailRenderer.*;

import com.sanigest.contract.company.event.SubscriptionNoticeEvent.Kind;
import com.sanigest.notification.config.FrontendProperties;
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
import com.sanigest.notification.validation.SubscriptionNoticeEventValidator;

import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import tools.jackson.databind.JsonNode;

/**
 * Prepares the emails about the subscription (SUBSCRIPTION_NOTICE by EMAIL). A single template: what changes between
 * notices is the text, which is decided here. It neither sends nor changes statuses, and the logs carry no company data.
 */
@Component
public class SubscriptionNoticeEmailRenderer implements NotificationRenderer {

    /** Subscription screen in the frontend. */
    static final String SUBSCRIPTION_PATH = "/team/subscription";
    /** The company's record in the SaniGest owners' panel (docs/platform-panel.md). */
    static final String PLATFORM_COMPANY_PATH = "/platform/companies/";
    private static final Logger log = LoggerFactory.getLogger(SubscriptionNoticeEmailRenderer.class);

    /** The notice's subject and title, text, button and name of the date in the detail ({@code null} = not shown). */
    private record Copy(String subject, String heading, String message, String action, String dateLabel) {}

    private final NotificationTemplateEngine templates;
    private final NotificationTemplateCatalog catalog;
    private final NotificationTemplateProperties properties;
    private final FrontendProperties frontend;
    private final RenderingMetrics metrics;

    public SubscriptionNoticeEmailRenderer(NotificationTemplateEngine templates, NotificationTemplateCatalog catalog,
                                           NotificationTemplateProperties properties, FrontendProperties frontend,
                                           RenderingMetrics metrics) {
        this.templates = templates;
        this.catalog = catalog;
        this.properties = properties;
        this.frontend = frontend;
        this.metrics = metrics;
    }

    @Override
    public NotificationType supportedType() {
        return NotificationType.SUBSCRIPTION_NOTICE;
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
            log.warn("Subscription email not prepared: notificationId={}, reason={}", notification.notificationId(),
                e.failure());
            throw e;
        }
    }

    private RenderedEmail doRender(NotificationDeliveryData n, UUID claimId) {
        requireEligible(n, claimId);
        JsonNode t = read(n, SubscriptionNoticeEventValidator.SOURCE_SERVICE);
        // The notices from before data.language and the messages for SaniGest do not carry it: the default one.
        String language = optional(t, "language");
        TemplateIdentifier template = catalog.identify(n.type(), n.templateKey(), n.templateVersion(),
            language == null ? properties.locale() : Locale.forLanguageTag(language));
        boolean english = template.language().equals("en");
        if (!t.path("companyId").asString("").equals(n.referenceId()) || !recipientMatches(text(t, "recipientEmail"), n.recipient())) {
            throw failure(RenderingFailure.INVALID_TEMPLATE_DATA);
        }
        String company = safeName(text(t, "companyName"));
        String plan = switch (text(t, "plan")) {
            case "BASIC" -> english ? "Basic" : "Básico";
            case "PRO" -> "Pro";
            default -> throw failure(RenderingFailure.INVALID_TEMPLATE_DATA);
        };
        String date = DateTimeFormatter
            .ofPattern(english ? "MMMM d, yyyy, h:mm a" : "d 'de' MMMM 'de' yyyy, h:mm a", template.locale())
            .format(instant(text(t, "date")).atZone(properties.zone()));
        Kind kind = kind(text(t, "kind"));
        boolean support = kind == Kind.SUPPORT_REQUEST;
        String replyTo = support ? email(text(t, "replyTo")) : null;
        Copy copy = support ? supportRequest(company, replyTo)
            : english ? englishCopy(kind, company, date) : spanishCopy(kind, company, date);

        Map<String, Object> v = new HashMap<>();
        v.put("applicationName", CompanyInvitationEmailRenderer.APPLICATION_NAME);
        v.put("companyName", company);
        v.put("heading", copy.heading());
        v.put("message", copy.message());
        v.put("planName", plan);
        v.put("actionLabel", copy.action());
        v.put("actionLink", frontend.baseUrl() + (support ? PLATFORM_COMPANY_PATH + n.referenceId() : SUBSCRIPTION_PATH));
        if (copy.dateLabel() != null) {
            v.put("dateLabel", copy.dateLabel());
            v.put("date", date);
        }
        String amount = optional(t, "amount");
        if (amount != null) v.put("amount", money(amount));
        String card = optional(t, "card");
        if (card != null) v.put("card", card);
        String reason = optional(t, "declineReason");
        if (reason != null) v.put("declineReason", reason);

        if (support) v.put("supportMessage", text(t, "message"));

        return new RenderedEmail(n.notificationId(), template, n.recipient(), EmailSubjectPolicy.requireSafe(copy.subject()),
            templates.renderHtml(template, v), templates.renderText(template, v), null, replyTo);
    }

    /** The date ends in "a. m." or "p. m.": it cannot close a sentence, or there would be two periods in a row. */
    private static Copy spanishCopy(Kind kind, String company, String date) {
        return switch (kind) {
            case TRIAL_ENDING -> new Copy("La prueba gratis de " + company + " termina pronto", "Tu prueba gratis termina pronto",
                "Elige un plan antes del " + date + " para seguir trabajando sin interrupciones. No pierdes los días que "
                    + "te quedan.", "Elegir un plan", "Fin de la prueba");
            case TRIAL_ENDED -> new Copy("La prueba gratis de " + company + " terminó", "Tu prueba gratis terminó",
                "Tienes hasta el " + date + " para elegir un plan; después, la empresa quedará en solo lectura. Mientras "
                    + "tanto puedes seguir trabajando.", "Elegir un plan", "Fecha límite para pagar");
            case PLAN_ENDING -> new Copy("El plan de " + company + " termina pronto", "Tu plan termina pronto",
                "La renovación automática está cancelada, así que el plan termina el " + date + " y la empresa quedará en "
                    + "solo lectura. Si quieres continuar, vuelve a activar la renovación antes de esa fecha.",
                "Ver la suscripción", "Fin del plan");
            case READ_ONLY -> new Copy(company + " quedó en solo lectura", "Tu empresa quedó en solo lectura",
                "La suscripción venció. Puedes consultar y exportar tus datos, pero no registrar nada nuevo. No se ha "
                    + "borrado nada: al pagar un plan, todo vuelve a funcionar.", "Reactivar la empresa", "Desde");
            case PAYMENT_APPROVED -> new Copy("Recibimos el pago de " + company, "Recibimos tu pago",
                "Gracias. El plan está activo.", "Ver la suscripción", "Vigente hasta");
            case RENEWAL_DECLINED -> new Copy("No pudimos renovar el plan de " + company, "No pudimos cobrar la renovación",
                "La tarjeta fue rechazada. Lo volveremos a intentar, pero puedes pagar ahora con otra tarjeta. Si no se "
                    + "completa el pago antes del " + date + ", la empresa quedará en solo lectura.", "Pagar ahora",
                "Fecha límite para pagar");
            case SUPPORT_REQUEST -> throw new IllegalArgumentException("It is not a notice for the company");
        };
    }

    private static Copy englishCopy(Kind kind, String company, String date) {
        return switch (kind) {
            case TRIAL_ENDING -> new Copy("The free trial for " + company + " ends soon", "Your free trial ends soon",
                "Choose a plan before " + date + " to keep working without interruptions. You don’t lose the days you have "
                    + "left.", "Choose a plan", "Trial ends");
            case TRIAL_ENDED -> new Copy("The free trial for " + company + " has ended", "Your free trial has ended",
                "You have until " + date + " to choose a plan; after that, the company becomes read-only. You can keep "
                    + "working in the meantime.", "Choose a plan", "Payment deadline");
            case PLAN_ENDING -> new Copy("The plan for " + company + " ends soon", "Your plan ends soon",
                "Automatic renewal is canceled, so the plan ends on " + date + " and the company becomes read-only. If you "
                    + "want to continue, resume the renewal before that date.", "See subscription", "Plan ends");
            case READ_ONLY -> new Copy(company + " is now read-only", "Your company is now read-only",
                "The subscription expired. You can view and export your data, but not record anything new. Nothing was "
                    + "deleted: when you pay for a plan, everything works again.", "Reactivate the company", "Since");
            case PAYMENT_APPROVED -> new Copy("We received the payment for " + company, "We received your payment",
                "Thank you. The plan is active.", "See subscription", "Active until");
            case RENEWAL_DECLINED -> new Copy("We couldn’t renew the plan for " + company, "We couldn’t charge the renewal",
                "The card was declined. We’ll try again, but you can pay now with another card. If the payment isn’t "
                    + "completed before " + date + ", the company becomes read-only.", "Pay now", "Payment deadline");
            case SUPPORT_REQUEST -> throw new IllegalArgumentException("It is not a notice for the company");
        };
    }

    /** The only one that SaniGest receives and not the company. */
    private static Copy supportRequest(String company, String replyTo) {
        return new Copy("Mensaje de " + company, "Mensaje de " + company,
            replyTo + " escribió desde SaniGest. Responde a este correo para contestarle.", "Abrir la ficha", "Enviado");
    }

    private static String email(String value) {
        try {
            return RecipientPolicy.normalize(NotificationChannel.EMAIL, value);
        } catch (IllegalArgumentException e) {
            throw failure(RenderingFailure.INVALID_TEMPLATE_DATA);
        }
    }

    private static Kind kind(String value) {
        try {
            return Kind.valueOf(value);
        } catch (IllegalArgumentException e) {
            throw failure(RenderingFailure.INVALID_TEMPLATE_DATA);
        }
    }

    private static Instant instant(String value) {
        try {
            return Instant.parse(value);
        } catch (DateTimeParseException e) {
            throw failure(RenderingFailure.INVALID_TEMPLATE_DATA);
        }
    }
}
