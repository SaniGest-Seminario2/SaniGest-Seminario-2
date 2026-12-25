package com.sanigest.company.mappers;

import com.google.protobuf.Timestamp;
import com.sanigest.company.config.SubscriptionProperties;
import com.sanigest.company.dtos.PageQuery;
import com.sanigest.company.dtos.PageResult;
import com.sanigest.company.dtos.PlatformViews.Access;
import com.sanigest.company.dtos.PlatformViews.CompanyDetail;
import com.sanigest.company.dtos.PlatformViews.CompanyFilter;
import com.sanigest.company.dtos.PlatformViews.CompanyRow;
import com.sanigest.company.dtos.PlatformViews.Payment;
import com.sanigest.company.dtos.PlatformViews.Summary;
import com.sanigest.company.enums.PlatformSituation;
import com.sanigest.company.enums.SubscriptionPlan;
import com.sanigest.company.enums.SubscriptionStatus;
import com.sanigest.contract.company.v1.*;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Arrays;

public final class PlatformGrpcMapper {

    private static final int MAX_QUERY = 100;

    private PlatformGrpcMapper() {}

    public static CompanyFilter filter(ListPlatformCompaniesRequest r) {
        String text = r.getQuery().strip();
        if (text.length() > MAX_QUERY) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "query: No debe superar " + MAX_QUERY + " caracteres");
        }
        return new CompanyFilter(PageQuery.of(r.getPage(), r.getSize()), text,
            optional(SubscriptionStatus.class, "status", r.getStatus()),
            optional(SubscriptionPlan.class, "plan", r.getPlan()),
            optional(PlatformSituation.class, "situation", r.getSituation()));
    }

    /** {@code null} = todos. */
    public static Boolean approved(String result) {
        return switch (result) {
            case "" -> null;
            case "APPROVED" -> true;
            case "DECLINED" -> false;
            default -> throw new ServiceException(ErrorCode.INVALID_ARGUMENT,
                "result: Valor no permitido. Valores: APPROVED, DECLINED");
        };
    }

    public static LocalDate endsOn(String value) {
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException e) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "endsOn: Debe ser una fecha AAAA-MM-DD");
        }
    }

    private static <E extends Enum<E>> E optional(Class<E> type, String field, String value) {
        if (value.isEmpty()) {
            return null;
        }
        return Arrays.stream(type.getEnumConstants()).filter(e -> e.name().equals(value)).findFirst()
            .orElseThrow(() -> new ServiceException(ErrorCode.INVALID_ARGUMENT, field + ": Valor no permitido"));
    }

    public static PlatformSummaryResponse toResponse(Summary s) {
        var response = PlatformSummaryResponse.newBuilder().setCurrency(SubscriptionProperties.CURRENCY)
            .setExpectedMonthly(s.expectedMonthly().toPlainString()).setFinishedTrials(s.finishedTrials())
            .setConvertedTrials(s.convertedTrials()).setEndingTrials(s.endingTrials()).setFailedRenewals(s.failedRenewals());
        s.statuses().forEach((status, companies) -> response.addStatuses(
            PlatformStatusCount.newBuilder().setStatus(status.name()).setCompanies(companies)));
        s.months().forEach(m -> response.addMonths(PlatformMonth.newBuilder().setMonth(m.month().toString())
            .setNewCompanies(m.newCompanies()).setCancellations(m.cancellations())
            .setCollected(m.collected().setScale(2).toPlainString())));
        return response.build();
    }

    public static ListPlatformCompaniesResponse toCompanies(PageResult<CompanyRow> page) {
        return ListPlatformCompaniesResponse.newBuilder()
            .addAllCompanies(page.items().stream().map(PlatformGrpcMapper::company).toList()).setPage(info(page)).build();
    }

    public static PlatformCompanyDetailResponse toResponse(CompanyDetail d) {
        return PlatformCompanyDetailResponse.newBuilder().setCompany(company(d.company()))
            .setLegalName(d.company().legalName()).setEmail(d.company().email())
            .addAllPayments(d.payments().stream().map(PlatformGrpcMapper::payment).toList()).build();
    }

    public static ListPlatformPaymentsResponse toPayments(PageResult<Payment> page) {
        return ListPlatformPaymentsResponse.newBuilder().addAllPayments(page.items().stream()
            .map(p -> PlatformPayment.newBuilder().setCompanyId(p.companyId()).setCompanyName(p.companyName())
                .setPayment(payment(p)).build()).toList()).setPage(info(page)).build();
    }

    public static ListPlatformAccessesResponse toAccesses(PageResult<Access> page) {
        return ListPlatformAccessesResponse.newBuilder().addAllAccesses(page.items().stream()
            .map(a -> PlatformAccess.newBuilder().setId(a.id().toString()).setOccurredAt(timestamp(a.occurredAt()))
                .setActorEmail(a.actorEmail()).setAction(a.action().name())
                .setCompanyId(a.companyId() == null ? 0 : a.companyId()).setCompanyName(text(a.companyName()))
                .setReason(text(a.reason())).build()).toList()).setPage(info(page)).build();
    }

    private static PlatformCompany company(CompanyRow c) {
        var company = PlatformCompany.newBuilder().setCompanyId(c.id()).setName(c.name()).setTaxId(c.taxId())
            .setPlan(c.plan().name()).setStatus(c.status().name()).setPeriodEnd(timestamp(c.periodEnd()))
            .setBlockedAt(timestamp(c.blockedAt())).setAutoRenew(c.autoRenew()).setFailedRenewals(c.failedRenewals())
            .setActiveUsers(c.activeUsers()).setMaxUsers(c.plan().maxUsers()).setAssistantQuestions(c.assistantQuestions())
            .setMaxAssistantQuestions(c.plan().assistantQuestionsPerMonth()).setMaxInvoices(c.plan().maxInvoicesPerMonth())
            .setCreatedAt(timestamp(c.createdAt())).setComplimentary(c.complimentary()).setPaid(c.paid());
        if (c.lastActivity() != null) {
            company.setLastActivity(timestamp(c.lastActivity()));
        }
        return company.build();
    }

    private static SubscriptionPayment payment(Payment p) {
        return SubscriptionPayment.newBuilder().setId(p.id().toString()).setPlan(p.plan().name())
            .setAmount(p.amount().toPlainString()).setCurrency(p.currency()).setApproved(p.approved())
            .setDeclineReason(text(p.declineReason())).setCreatedAt(timestamp(p.createdAt())).build();
    }

    private static PageInfo info(PageResult<?> page) {
        return PageInfo.newBuilder().setPage(page.page()).setSize(page.size()).setTotalElements(page.totalElements())
            .setTotalPages(page.totalPages()).build();
    }

    private static String text(String value) {
        return value == null ? "" : value;
    }

    private static Timestamp timestamp(Instant value) {
        return Timestamp.newBuilder().setSeconds(value.getEpochSecond()).setNanos(value.getNano()).build();
    }
}
