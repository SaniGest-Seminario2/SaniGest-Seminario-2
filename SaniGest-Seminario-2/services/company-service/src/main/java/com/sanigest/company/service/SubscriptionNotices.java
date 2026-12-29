package com.sanigest.company.service;

import com.sanigest.company.config.OutboxProperties;
import com.sanigest.company.dtos.CompanySettingsValues;
import com.sanigest.company.dtos.OutboxMessage;
import com.sanigest.company.entity.CompanySubscription;
import com.sanigest.company.enums.SubscriptionPlan;
import com.sanigest.company.repository.CompanyRepository;
import com.sanigest.company.repository.CompanySettingsRepository;
import com.sanigest.contract.company.event.SubscriptionNoticeEvent;
import com.sanigest.contract.company.event.SubscriptionNoticeEvent.Kind;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Registra en el outbox los correos sobre la suscripción, en la misma transacción que el cambio que avisan. Van al correo
 * de la empresa y en el idioma de su configuración (salvo {@link #supportRequest}, que va a SaniGest y siempre en español):
 * los vencimientos ocurren sin ningún usuario conectado y Company Service no guarda el correo ni el idioma del propietario.
 */
@Component
public class SubscriptionNotices {

    /** Los motivos de la pasarela llegan en español. Uno que no esté aquí se envía tal cual. */
    private static final Map<String, String> ENGLISH_REASONS = Map.of("Fondos insuficientes", "Insufficient funds");

    private final CompanyRepository companies;
    private final CompanySettingsRepository settings;
    private final OutboxEventService outbox;
    private final String topic;

    public SubscriptionNotices(CompanyRepository companies, CompanySettingsRepository settings, OutboxEventService outbox,
            OutboxProperties properties) {
        this.companies = companies;
        this.settings = settings;
        this.outbox = outbox;
        this.topic = properties.topics().subscriptionNotifications();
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

    /** Mensaje de la empresa para SaniGest, que responde a {@code replyTo}. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void supportRequest(CompanySubscription s, String supportEmail, String message, String replyTo, Instant now) {
        var company = companies.findById(s.getCompanyId()).orElseThrow();
        append(new SubscriptionNoticeEvent.Data(company.getId(), Kind.SUPPORT_REQUEST, company.getName(), supportEmail,
            s.getPlan().name(), now, null, null, null, message, replyTo), now);
    }

    private void append(CompanySubscription s, Kind kind, SubscriptionPlan plan, Instant date, BigDecimal amount,
            String reason, Instant now) {
        var company = companies.findById(s.getCompanyId()).orElseThrow();
        // Sin correo no hay a quién avisar, y eso no puede deshacer un cobro.
        if (company.getEmail() == null || company.getEmail().isBlank()) {
            return;
        }
        String language = settings.languageOf(company.getId());
        boolean english = CompanySettingsValues.ENGLISH.equals(language);
        // La tarjeta acompaña al importe: en los vencimientos no hay ninguno de los dos.
        append(new SubscriptionNoticeEvent.Data(company.getId(), kind, company.getName(), company.getEmail(), plan.name(),
            date, amount == null ? null : amount.toPlainString(), amount == null ? null : card(s, english),
            english && reason != null ? ENGLISH_REASONS.getOrDefault(reason, reason) : reason, null, null, language), now);
    }

    private void append(SubscriptionNoticeEvent.Data data, Instant now) {
        var event = SubscriptionNoticeEvent.of(UUID.randomUUID(), now, data);
        outbox.append(new OutboxMessage(event.eventId(), event.eventType(), event.eventVersion(), event.aggregateType(),
            event.aggregateId(), topic, event.aggregateId(), event));
    }

    private static String card(CompanySubscription s, boolean english) {
        return s.getCardLast4() == null ? null
            : s.getCardBrand() + (english ? " ending in " : " terminada en ") + s.getCardLast4();
    }
}
