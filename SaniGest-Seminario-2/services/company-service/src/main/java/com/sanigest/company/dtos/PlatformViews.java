package com.sanigest.company.dtos;

import com.sanigest.company.enums.PlatformAction;
import com.sanigest.company.enums.PlatformSituation;
import com.sanigest.company.enums.SubscriptionPlan;
import com.sanigest.company.enums.SubscriptionStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Lo que muestra el panel de plataforma: consumo y estado, nunca los datos de negocio de una empresa. */
public final class PlatformViews {

    private PlatformViews() {}

    /** {@code month}: cobros aprobados, empresas nuevas y empresas que desactivaron la renovación. */
    public record Month(YearMonth month, int newCompanies, int cancellations, BigDecimal collected) {}

    public record Summary(Map<SubscriptionStatus, Integer> statuses, BigDecimal expectedMonthly, List<Month> months,
                          int finishedTrials, int convertedTrials, int endingTrials, int failedRenewals) {}

    /** Los filtros nulos no filtran; {@code text} vacío tampoco. */
    public record CompanyFilter(PageQuery page, String text, SubscriptionStatus status, SubscriptionPlan plan,
                                PlatformSituation situation) {}

    /** {@code lastActivity} es {@code null} si nadie la ha usado desde que se anota. */
    public record CompanyRow(long id, String name, String legalName, String taxId, String email, SubscriptionPlan plan,
                             SubscriptionStatus status, Instant periodEnd, Instant blockedAt, boolean autoRenew,
                             int failedRenewals, int activeUsers, int assistantQuestions, Instant lastActivity,
                             Instant createdAt, boolean complimentary, boolean paid) {}

    public record Payment(UUID id, long companyId, String companyName, SubscriptionPlan plan, BigDecimal amount,
                          String currency, boolean approved, String declineReason, Instant createdAt) {}

    public record CompanyDetail(CompanyRow company, List<Payment> payments) {}

    /** {@code companyId}, {@code companyName} y {@code reason} son {@code null} en las pantallas generales. */
    public record Access(UUID id, Instant occurredAt, String actorEmail, PlatformAction action, Long companyId,
                         String companyName, String reason) {}
}
