package com.sanigest.gateway.dtos;

import com.sanigest.gateway.dtos.SubscriptionBodies.Payment;

import java.util.List;
import java.util.Map;

/** Cuerpos REST del panel de plataforma. El dinero viaja como texto decimal y las fechas en ISO-8601 UTC. */
public final class PlatformBodies {

    private PlatformBodies() {}

    /** {@code month}: AAAA-MM. */
    public record Month(String month, int newCompanies, int cancellations, String collected) {}

    /** {@code statuses}: empresas por estado de la suscripción. */
    public record Summary(String currency, Map<String, Integer> statuses, String expectedMonthly, List<Month> months,
                          int finishedTrials, int convertedTrials, int endingTrials, int failedRenewals) {}

    public record Usage(Integer used, int max) {}

    /**
     * {@code blockedAt}: desde cuándo queda en solo lectura si no paga. {@code lastActivity} es {@code null} si no hay;
     * {@code invoices.used}, si billing-service no respondió. {@code paid}: tiene o tuvo un plan pagado.
     */
    public record Company(long companyId, String name, String taxId, String plan, String status, String periodEnd,
                          String blockedAt, boolean autoRenew, int failedRenewals, Usage users, Usage invoices,
                          Usage assistantQuestions, String lastActivity, String createdAt, boolean complimentary,
                          boolean paid) {}

    public record CompanyDetail(Company company, String legalName, String email, List<Payment> payments) {}

    public record CompanyPayment(long companyId, String companyName, Payment payment) {}

    /** {@code companyId}, {@code companyName} y {@code reason} son {@code null} en las pantallas generales. */
    public record Access(String id, String occurredAt, String actorEmail, String action, Long companyId, String companyName,
                         String reason) {}
}
