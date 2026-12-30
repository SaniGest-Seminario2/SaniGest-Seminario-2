package com.sanigest.gateway.mappers;

import static com.sanigest.gateway.mappers.SubscriptionRestMapper.blankToNull;
import static com.sanigest.gateway.mappers.SubscriptionRestMapper.instant;

import com.sanigest.contract.company.v1.ListPlatformAccessesResponse;
import com.sanigest.contract.company.v1.ListPlatformCompaniesResponse;
import com.sanigest.contract.company.v1.ListPlatformPaymentsResponse;
import com.sanigest.contract.company.v1.PageInfo;
import com.sanigest.contract.company.v1.PlatformCompany;
import com.sanigest.contract.company.v1.PlatformCompanyDetailResponse;
import com.sanigest.contract.company.v1.PlatformStatusCount;
import com.sanigest.contract.company.v1.PlatformSummaryResponse;
import com.sanigest.gateway.dtos.PageBody;
import com.sanigest.gateway.dtos.PlatformBodies.Access;
import com.sanigest.gateway.dtos.PlatformBodies.Company;
import com.sanigest.gateway.dtos.PlatformBodies.CompanyDetail;
import com.sanigest.gateway.dtos.PlatformBodies.CompanyPayment;
import com.sanigest.gateway.dtos.PlatformBodies.Month;
import com.sanigest.gateway.dtos.PlatformBodies.Summary;
import com.sanigest.gateway.dtos.PlatformBodies.Usage;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

public final class PlatformRestMapper {

    private PlatformRestMapper() {}

    public static Summary summary(PlatformSummaryResponse s) {
        return new Summary(s.getCurrency(),
            s.getStatusesList().stream().collect(Collectors.toMap(PlatformStatusCount::getStatus,
                PlatformStatusCount::getCompanies)),
            s.getExpectedMonthly(),
            s.getMonthsList().stream().map(m -> new Month(m.getMonth(), m.getNewCompanies(), m.getCancellations(),
                m.getCollected())).toList(),
            s.getFinishedTrials(), s.getConvertedTrials(), s.getEndingTrials(), s.getFailedRenewals());
    }

    /** {@code invoices}: issued in the month per company; empty if they could not be queried. */
    public static PageBody<Company> companies(ListPlatformCompaniesResponse r, Optional<Map<Long, Integer>> invoices) {
        return page(r.getCompaniesList().stream().map(c -> company(c, invoices)).toList(), r.getPage());
    }

    public static CompanyDetail detail(PlatformCompanyDetailResponse d, Optional<Map<Long, Integer>> invoices) {
        return new CompanyDetail(company(d.getCompany(), invoices), d.getLegalName(), d.getEmail(),
            d.getPaymentsList().stream().map(SubscriptionRestMapper::payment).toList());
    }

    public static PageBody<CompanyPayment> payments(ListPlatformPaymentsResponse r) {
        return page(r.getPaymentsList().stream().map(p -> new CompanyPayment(p.getCompanyId(), p.getCompanyName(),
            SubscriptionRestMapper.payment(p.getPayment()))).toList(), r.getPage());
    }

    public static PageBody<Access> accesses(ListPlatformAccessesResponse r) {
        return page(r.getAccessesList().stream().map(a -> new Access(a.getId(), instant(a.getOccurredAt()),
            a.getActorEmail(), a.getAction(), a.getCompanyId() == 0 ? null : a.getCompanyId(),
            blankToNull(a.getCompanyName()), blankToNull(a.getReason()))).toList(), r.getPage());
    }

    private static Company company(PlatformCompany c, Optional<Map<Long, Integer>> invoices) {
        return new Company(c.getCompanyId(), c.getName(), c.getTaxId(), c.getPlan(), c.getStatus(),
            instant(c.getPeriodEnd()), instant(c.getBlockedAt()), c.getAutoRenew(), c.getFailedRenewals(),
            new Usage(c.getActiveUsers(), c.getMaxUsers()),
            new Usage(invoices.map(issued -> issued.getOrDefault(c.getCompanyId(), 0)).orElse(null), c.getMaxInvoices()),
            new Usage(c.getAssistantQuestions(), c.getMaxAssistantQuestions()),
            c.hasLastActivity() ? instant(c.getLastActivity()) : null, instant(c.getCreatedAt()), c.getComplimentary(),
            c.getPaid());
    }

    private static <T> PageBody<T> page(List<T> items, PageInfo page) {
        return new PageBody<>(items, page.getPage(), page.getSize(), page.getTotalElements(), page.getTotalPages());
    }
}
