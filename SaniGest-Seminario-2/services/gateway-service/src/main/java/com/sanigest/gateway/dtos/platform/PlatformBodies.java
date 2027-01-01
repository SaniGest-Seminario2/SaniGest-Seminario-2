package com.sanigest.gateway.dtos.platform;

import com.sanigest.gateway.dtos.subscription.SubscriptionBodies.Payment;
import com.sanigest.gateway.openapi.AllowedValues;

import java.util.List;
import java.util.Map;

import org.jspecify.annotations.Nullable;

/** REST bodies of the platform panel. Money travels as decimal text and dates in ISO-8601 UTC. */
public final class PlatformBodies {

    private PlatformBodies() {}

    /** {@code month}: YYYY-MM. */
    public record Month(String month, int newCompanies, int cancellations, String collected) {}

    /** {@code statuses}: companies by subscription status. */
    public record Summary(String currency, Map<String, Integer> statuses, String expectedMonthly, List<Month> months,
                          int finishedTrials, int convertedTrials, int endingTrials, int failedRenewals) {}

    public record Usage(@Nullable Integer used, int max) {}

    /**
     * {@code blockedAt}: from when it becomes read-only if it does not pay. {@code lastActivity} is {@code null} if
     * there is none; {@code invoices.used}, if billing-service did not respond. {@code paid}: it has or had a paid
     * plan.
     */
    public record Company(
        long companyId,
        String name,
        String taxId,
        @AllowedValues({"BASIC", "PRO"}) String plan,
        @AllowedValues({"TRIAL", "ACTIVE", "PAST_DUE", "READ_ONLY", "CANCELED", "SUSPENDED"}) String status,
        String periodEnd,
        String blockedAt,
        boolean autoRenew,
        int failedRenewals,
        Usage users,
        Usage invoices,
        Usage assistantQuestions,
        @Nullable String lastActivity,
        String createdAt,
        boolean complimentary,
        boolean paid
    ) {}

    public record CompanyDetail(Company company, String legalName, String email, List<Payment> payments) {}

    public record CompanyPayment(long companyId, String companyName, Payment payment) {}

    /** {@code companyId}, {@code companyName} and {@code reason} are {@code null} on the general screens. */
    public record Access(
        String id,
        String occurredAt,
        String actorEmail,
        @AllowedValues({
            "SUMMARY_VIEWED", "COMPANIES_VIEWED", "COMPANY_OPENED", "PAYMENTS_VIEWED", "ACCESSES_VIEWED",
            "COMPLIMENTARY_GRANTED", "COMPLIMENTARY_REVOKED", "TRIAL_EXTENDED", "COMPANY_SUSPENDED",
            "COMPANY_REACTIVATED"}) String action,
        @Nullable Long companyId,
        @Nullable String companyName,
        @Nullable String reason
    ) {}
}
