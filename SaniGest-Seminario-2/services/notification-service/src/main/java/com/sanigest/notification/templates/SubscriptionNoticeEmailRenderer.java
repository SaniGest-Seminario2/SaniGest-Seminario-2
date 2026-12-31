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
import java.time.format.DateTimeParseException;
import java.util.HashMap;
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
        TemplateIdentifier template = catalog.identify(n.type(), n.templateKey(), n.templateVersion(), locale(t, properties));
        var texts = EmailTexts.of(template);
        if (!t.path("companyId").asString("").equals(n.referenceId()) || !recipientMatches(text(t, "recipientEmail"), n.recipient())) {
            throw failure(RenderingFailure.INVALID_TEMPLATE_DATA);
        }
        String company = safeName(text(t, "companyName"));
        String plan = switch (text(t, "plan")) {
            case "BASIC" -> texts.text("plan.BASIC");
            case "PRO" -> texts.text("plan.PRO");
            default -> throw failure(RenderingFailure.INVALID_TEMPLATE_DATA);
        };
        String date = texts.format("dateTime").format(instant(text(t, "date")).atZone(properties.zone()));
        Kind kind = kind(text(t, "kind"));
        boolean support = kind == Kind.SUPPORT_REQUEST;
        String replyTo = support ? email(text(t, "replyTo")) : null;
        String notice = "subscription." + kind + ".";
        var values = new HashMap<>(Map.of("company", company, "date", date));
        if (support) values.put("replyTo", replyTo);

        Map<String, Object> v = new HashMap<>();
        v.put("applicationName", CompanyInvitationEmailRenderer.APPLICATION_NAME);
        v.put("companyName", company);
        v.put("heading", texts.text(notice + "heading", values));
        v.put("message", texts.text(notice + "message", values));
        v.put("planName", plan);
        v.put("actionLabel", texts.text(notice + "action"));
        v.put("actionLink", frontend.baseUrl() + (support ? PLATFORM_COMPANY_PATH + n.referenceId() : SUBSCRIPTION_PATH));
        v.put("dateLabel", texts.text(notice + "dateLabel"));
        v.put("date", date);
        String amount = optional(t, "amount");
        if (amount != null) v.put("amount", money(amount));
        String card = optional(t, "card");
        if (card != null) v.put("card", card);
        String reason = optional(t, "declineReason");
        if (reason != null) v.put("declineReason", reason);

        if (support) v.put("supportMessage", text(t, "message"));

        return new RenderedEmail(n.notificationId(), template, n.recipient(), EmailSubjectPolicy.requireSafe(texts.text(notice + "subject", values)),
            templates.renderHtml(template, v), templates.renderText(template, v), null, replyTo);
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
