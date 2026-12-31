package com.sanigest.company.service;

import com.sanigest.company.config.CompanyEventProperties;
import com.sanigest.company.entity.CompanySubscription;
import com.sanigest.company.enums.SubscriptionPlan;
import com.sanigest.company.repository.CompanyRepository;
import com.sanigest.company.repository.CompanySettingsRepository;
import com.sanigest.contract.company.event.SubscriptionNoticeEvent;
import com.sanigest.contract.company.event.SubscriptionNoticeEvent.Kind;
import com.sanigest.outbox.OutboxMessage;
import com.sanigest.outbox.OutboxWriter;
import com.sanigest.validation.LanguageTexts;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Records in the outbox the emails about the subscription, in the same transaction as the change they announce. They go to
 * the company's email and in the language of its settings (except {@link #supportRequest}, which goes to SaniGest and
 * always in Spanish): expiries happen without any user connected and Company Service stores neither the owner's email nor
 * their language.
 */
@Component
public class SubscriptionNotices {

    private static final LanguageTexts TEXTS = LanguageTexts.load("subscriptions");

    private final CompanyRepository companies;
    private final CompanySettingsRepository settings;
    private final OutboxWriter outbox;
    private final String topic;

    public SubscriptionNotices(CompanyRepository companies, CompanySettingsRepository settings, OutboxWriter outbox,
            CompanyEventProperties events) {
        this.companies = companies;
        this.settings = settings;
        this.outbox = outbox;
        this.topic = events.subscriptionNotificationsTopic();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void expiry(CompanySubscription s, Kind kind, Instant now) {
        Instant date = switch (kind) {
            case TRIAL_ENDED -> s.getGraceUntil();
            case READ_ONLY -> s.blockedAt();
            default -> s.getPeriodEnd();
        };
        append(s, kind, s.getPlan(), date, null, null, now);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void paymentApproved(CompanySubscription s, BigDecimal amount, Instant now) {
        append(s, Kind.PAYMENT_APPROVED, s.getPlan(), s.getPeriodEnd(), amount, null, now);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void renewalDeclined(CompanySubscription s, SubscriptionPlan plan, BigDecimal amount, String reason, Instant now) {
        append(s, Kind.RENEWAL_DECLINED, plan, s.getGraceUntil(), amount, reason, now);
    }

    /** Message from the company to SaniGest, which replies to {@code replyTo}. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void supportRequest(CompanySubscription s, String supportEmail, String message, String replyTo, Instant now) {
        var company = companies.findById(s.getCompanyId()).orElseThrow();
        append(new SubscriptionNoticeEvent.Data(company.getId(), Kind.SUPPORT_REQUEST, company.getName(), supportEmail,
            s.getPlan().name(), now, null, null, null, message, replyTo), now);
    }

    private void append(CompanySubscription s, Kind kind, SubscriptionPlan plan, Instant date, BigDecimal amount,
            String reason, Instant now) {
        var company = companies.findById(s.getCompanyId()).orElseThrow();
        // Without an email there is nobody to notify, and that cannot undo a charge.
        if (company.getEmail() == null || company.getEmail().isBlank()) {
            return;
        }
        String language = settings.languageOf(company);
        // The card goes along with the amount: in expiries there is neither.
        append(new SubscriptionNoticeEvent.Data(company.getId(), kind, company.getName(), company.getEmail(), plan.name(),
            date, amount == null ? null : amount.toPlainString(), amount == null ? null : card(s, language),
            reason(reason, language), null, null, language), now);
    }

    private void append(SubscriptionNoticeEvent.Data data, Instant now) {
        var event = SubscriptionNoticeEvent.of(UUID.randomUUID(), now, data);
        outbox.append(new OutboxMessage(event.eventId(), event.eventType(), event.eventVersion(), event.aggregateType(),
            event.aggregateId(), topic, event.aggregateId(), event));
    }

    private static String card(CompanySubscription s, String language) {
        return s.getCardLast4() == null ? null
            : TEXTS.text(language, "card", Map.of("brand", s.getCardBrand(), "last4", s.getCardLast4()));
    }

    /** A reason that is not in the texts is sent as the provider wrote it. */
    private static String reason(String reason, String language) {
        return TEXTS.everyLanguage("insufficientFunds").contains(reason) ? TEXTS.text(language, "insufficientFunds") : reason;
    }
}
