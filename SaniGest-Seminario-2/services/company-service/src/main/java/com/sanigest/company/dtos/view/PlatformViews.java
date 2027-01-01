package com.sanigest.company.dtos.view;

import com.sanigest.company.dtos.query.PageQuery;
import com.sanigest.company.enums.action.PlatformAction;
import com.sanigest.company.enums.status.PlatformSituation;
import com.sanigest.company.enums.status.SubscriptionStatus;
import com.sanigest.company.enums.type.SubscriptionPlan;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** What the platform panel shows: usage and status, never a company's business data. */
public final class PlatformViews {

    private PlatformViews() {}

    /** {@code month}: approved charges, new companies and companies that turned off renewal. */
    public record Month(YearMonth month, int newCompanies, int cancellations, BigDecimal collected) {}

    public record Summary(Map<SubscriptionStatus, Integer> statuses, BigDecimal expectedMonthly, List<Month> months,
                          int finishedTrials, int convertedTrials, int endingTrials, int failedRenewals) {}

    /** Null filters do not filter; neither does an empty {@code text}. */
    public record CompanyFilter(PageQuery page, String text, SubscriptionStatus status, SubscriptionPlan plan,
                                PlatformSituation situation) {}

    /** {@code lastActivity} is {@code null} if nobody has used it since it started being recorded. */
    public record CompanyRow(long id, String name, String legalName, String taxId, String email, SubscriptionPlan plan,
                             SubscriptionStatus status, Instant periodEnd, Instant blockedAt, boolean autoRenew,
                             int failedRenewals, int activeUsers, int assistantQuestions, Instant lastActivity,
                             Instant createdAt, boolean complimentary, boolean paid) {}

    public record Payment(UUID id, long companyId, String companyName, SubscriptionPlan plan, BigDecimal amount,
                          String currency, boolean approved, String declineReason, Instant createdAt) {}

    public record CompanyDetail(CompanyRow company, List<Payment> payments) {}

    /** {@code companyId}, {@code companyName} and {@code reason} are {@code null} on the general screens. */
    public record Access(UUID id, Instant occurredAt, String actorEmail, PlatformAction action, Long companyId,
                         String companyName, String reason) {}
}
