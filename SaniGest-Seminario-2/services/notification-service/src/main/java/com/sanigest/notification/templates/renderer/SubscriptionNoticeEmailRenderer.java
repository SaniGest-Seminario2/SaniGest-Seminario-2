package com.sanigest.notification.templates.renderer;

import static com.sanigest.notification.templates.renderer.InvoiceIssuedEmailRenderer.*;

import com.sanigest.contract.company.event.SubscriptionNoticeEvent.Kind;
import com.sanigest.notification.config.properties.FrontendProperties;
import com.sanigest.notification.config.properties.NotificationTemplateProperties;
import com.sanigest.notification.dtos.NotificationDeliveryData;
import com.sanigest.notification.dtos.RenderedEmail;
import com.sanigest.notification.dtos.TemplateIdentifier;
import com.sanigest.notification.enums.failure.RenderingFailure;
import com.sanigest.notification.enums.type.NotificationChannel;
import com.sanigest.notification.enums.type.NotificationType;
import com.sanigest.notification.exceptions.NotificationRenderingException;
import com.sanigest.notification.messaging.validation.SubscriptionNoticeEventValidator;
import com.sanigest.notification.metrics.RenderingMetrics;
import com.sanigest.notification.policy.EmailSubjectPolicy;
import com.sanigest.notification.policy.RecipientPolicy;
import com.sanigest.notification.templates.NotificationTemplateCatalog;
import com.sanigest.notification.templates.NotificationTemplateEngine;
import com.sanigest.notification.utils.text.EmailTexts;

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
            metrics.recordSuccess(supportedType().name(), email.template().key(), email.template().version(),
                Duration.ofNanos(System.nanoTime() - start));
            return email;
        } catch (NotificationRenderingException exception) {
            metrics.recordFailure(supportedType().name(), exception.failure(),
                Duration.ofNanos(System.nanoTime() - start));
            log.warn("Subscription email not prepared: notificationId={}, reason={}", notification.notificationId(),
                exception.failure());
            throw exception;
        }
    }

    private RenderedEmail doRender(NotificationDeliveryData delivery, UUID claimId) {
        requireEligible(delivery, claimId);
        JsonNode recipient = read(delivery, SubscriptionNoticeEventValidator.SOURCE_SERVICE);
        // The notices from before data.language and the messages for SaniGest do not carry it: the default one.
        TemplateIdentifier template = catalog.identify(delivery.type(), delivery.templateKey(),
            delivery.templateVersion(), resolveLocale(recipient, properties));
        var texts = EmailTexts.of(template);
        if (!recipient.path("companyId").asString("")
            .equals(delivery.referenceId())
            || !recipientMatches(requireText(recipient, "recipientEmail"), delivery.recipient())) {
            throw renderingFailure(RenderingFailure.INVALID_TEMPLATE_DATA);
        }
        String company = safeName(requireText(recipient, "companyName"));
        String plan = switch (requireText(recipient, "plan")) {
            case "BASIC" -> texts.text("plan.BASIC");
            case "PRO" -> texts.text("plan.PRO");
            default -> throw renderingFailure(RenderingFailure.INVALID_TEMPLATE_DATA);
        };
        String date = texts.format("dateTime")
            .format(parseInstant(requireText(recipient, "date")).atZone(properties.zone()));
        Kind kind = parseKind(requireText(recipient, "kind"));
        boolean support = kind == Kind.SUPPORT_REQUEST;
        String replyTo = support ? requireEmail(requireText(recipient, "replyTo")) : null;
        String notice = "subscription." + kind + ".";
        var values = new HashMap<>(Map.of("company", company, "date", date));
        if (support) values.put("replyTo", replyTo);

        Map<String, Object> value = new HashMap<>();
        value.put("applicationName", CompanyInvitationEmailRenderer.APPLICATION_NAME);
        value.put("companyName", company);
        value.put("heading", texts.text(notice + "heading", values));
        value.put("message", texts.text(notice + "message", values));
        value.put("planName", plan);
        value.put("actionLabel", texts.text(notice + "action"));
        value.put("actionLink", frontend.baseUrl()
            + (support ? PLATFORM_COMPANY_PATH + delivery.referenceId() : SUBSCRIPTION_PATH));
        value.put("dateLabel", texts.text(notice + "dateLabel"));
        value.put("date", date);
        String amount = optionalText(recipient, "amount");
        if (amount != null) value.put("amount", formatMoney(amount));
        String card = optionalText(recipient, "card");
        if (card != null) value.put("card", card);
        String reason = optionalText(recipient, "declineReason");
        if (reason != null) value.put("declineReason", reason);

        if (support) value.put("supportMessage", requireText(recipient, "message"));

        return new RenderedEmail(delivery.notificationId(), template, delivery.recipient(),
            EmailSubjectPolicy.requireSafe(texts.text(notice + "subject", values)),
            templates.renderHtml(template, value), templates.renderText(template, value), null, replyTo);
    }

    private static String requireEmail(String value) {
        try {
            return RecipientPolicy.normalize(NotificationChannel.EMAIL, value);
        } catch (IllegalArgumentException exception) {
            throw renderingFailure(RenderingFailure.INVALID_TEMPLATE_DATA);
        }
    }

    private static Kind parseKind(String value) {
        try {
            return Kind.valueOf(value);
        } catch (IllegalArgumentException exception) {
            throw renderingFailure(RenderingFailure.INVALID_TEMPLATE_DATA);
        }
    }

    private static Instant parseInstant(String value) {
        try {
            return Instant.parse(value);
        } catch (DateTimeParseException exception) {
            throw renderingFailure(RenderingFailure.INVALID_TEMPLATE_DATA);
        }
    }
}
