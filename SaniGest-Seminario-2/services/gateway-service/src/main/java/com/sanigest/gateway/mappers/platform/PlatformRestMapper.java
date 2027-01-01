package com.sanigest.gateway.mappers.platform;

import static com.sanigest.gateway.mappers.subscription.SubscriptionRestMapper.blankToNull;
import static com.sanigest.gateway.mappers.subscription.SubscriptionRestMapper.formatInstant;

import com.sanigest.contract.company.v1.ListPlatformAccessesResponse;
import com.sanigest.contract.company.v1.ListPlatformCompaniesResponse;
import com.sanigest.contract.company.v1.ListPlatformPaymentsResponse;
import com.sanigest.contract.company.v1.PageInfo;
import com.sanigest.contract.company.v1.PlatformCompany;
import com.sanigest.contract.company.v1.PlatformCompanyDetailResponse;
import com.sanigest.contract.company.v1.PlatformStatusCount;
import com.sanigest.contract.company.v1.PlatformSummaryResponse;
import com.sanigest.gateway.dtos.common.PageBody;
import com.sanigest.gateway.dtos.platform.PlatformBodies.Access;
import com.sanigest.gateway.dtos.platform.PlatformBodies.Company;
import com.sanigest.gateway.dtos.platform.PlatformBodies.CompanyDetail;
import com.sanigest.gateway.dtos.platform.PlatformBodies.CompanyPayment;
import com.sanigest.gateway.dtos.platform.PlatformBodies.Month;
import com.sanigest.gateway.dtos.platform.PlatformBodies.Summary;
import com.sanigest.gateway.dtos.platform.PlatformBodies.Usage;
import com.sanigest.gateway.mappers.subscription.SubscriptionRestMapper;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

public final class PlatformRestMapper {

    private PlatformRestMapper() {}

    public static Summary toSummary(PlatformSummaryResponse response) {
        return new Summary(response.getCurrency(),
            response.getStatusesList().stream().collect(Collectors.toMap(PlatformStatusCount::getStatus,
                PlatformStatusCount::getCompanies)),
            response.getExpectedMonthly(),
            response.getMonthsList().stream()
            .map(platformMonth -> new Month(platformMonth.getMonth(), platformMonth.getNewCompanies(),
                platformMonth.getCancellations(),
                platformMonth.getCollected())).toList(),
            response.getFinishedTrials(), response.getConvertedTrials(), response.getEndingTrials(),
            response.getFailedRenewals());
    }

    /** {@code invoices}: issued in the month per company; empty if they could not be queried. */
    public static PageBody<Company> toCompanies(ListPlatformCompaniesResponse response,
        Optional<Map<Long, Integer>> invoices) {
        return toPage(response.getCompaniesList().stream().map(platformCompany -> toCompany(platformCompany, invoices))
            .toList(), response.getPage());
    }

    public static CompanyDetail toDetail(PlatformCompanyDetailResponse response,
        Optional<Map<Long, Integer>> invoices) {
        return new CompanyDetail(toCompany(response.getCompany(), invoices), response.getLegalName(),
            response.getEmail(),
            response.getPaymentsList().stream().map(SubscriptionRestMapper::toPayment).toList());
    }

    public static PageBody<CompanyPayment> toPayments(ListPlatformPaymentsResponse response) {
        return toPage(response.getPaymentsList().stream()
            .map(platformPayment -> new CompanyPayment(platformPayment.getCompanyId(), platformPayment.getCompanyName(),
            SubscriptionRestMapper.toPayment(platformPayment.getPayment()))).toList(), response.getPage());
    }

    public static PageBody<Access> toAccesses(ListPlatformAccessesResponse response) {
        return toPage(response.getAccessesList().stream()
            .map(platformAccess -> new Access(platformAccess.getId(), formatInstant(platformAccess.getOccurredAt()),
            platformAccess.getActorEmail(), platformAccess.getAction(),
            platformAccess.getCompanyId() == 0 ? null : platformAccess.getCompanyId(),
            blankToNull(platformAccess.getCompanyName()), blankToNull(platformAccess.getReason()))).toList(),
            response.getPage());
    }

    private static Company toCompany(PlatformCompany platformCompany, Optional<Map<Long, Integer>> invoices) {
        return new Company(platformCompany.getCompanyId(), platformCompany.getName(), platformCompany.getTaxId(),
            platformCompany.getPlan(), platformCompany.getStatus(),
            formatInstant(platformCompany.getPeriodEnd()), formatInstant(platformCompany.getBlockedAt()),
            platformCompany.getAutoRenew(), platformCompany.getFailedRenewals(),
            new Usage(platformCompany.getActiveUsers(), platformCompany.getMaxUsers()),
            new Usage(invoices.map(issued -> issued.getOrDefault(platformCompany.getCompanyId(), 0)).orElse(null),
                platformCompany.getMaxInvoices()),
            new Usage(platformCompany.getAssistantQuestions(), platformCompany.getMaxAssistantQuestions()),
            platformCompany.hasLastActivity() ? formatInstant(platformCompany.getLastActivity()) : null,
            formatInstant(platformCompany.getCreatedAt()), platformCompany.getComplimentary(),
            platformCompany.getPaid());
    }

    private static <T> PageBody<T> toPage(List<T> items, PageInfo page) {
        return new PageBody<>(items, page.getPage(), page.getSize(), page.getTotalElements(), page.getTotalPages());
    }
}
