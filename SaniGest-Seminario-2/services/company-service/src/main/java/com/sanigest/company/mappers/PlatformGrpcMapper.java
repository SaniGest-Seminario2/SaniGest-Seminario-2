package com.sanigest.company.mappers;

import com.google.protobuf.Timestamp;
import com.sanigest.company.config.properties.SubscriptionProperties;
import com.sanigest.company.dtos.query.PageQuery;
import com.sanigest.company.dtos.view.PlatformViews.Access;
import com.sanigest.company.dtos.view.PlatformViews.CompanyDetail;
import com.sanigest.company.dtos.view.PlatformViews.CompanyFilter;
import com.sanigest.company.dtos.view.PlatformViews.CompanyRow;
import com.sanigest.company.dtos.view.PlatformViews.Payment;
import com.sanigest.company.dtos.view.PlatformViews.Summary;
import com.sanigest.company.enums.status.PlatformSituation;
import com.sanigest.company.enums.status.SubscriptionStatus;
import com.sanigest.company.enums.type.SubscriptionPlan;
import com.sanigest.contract.company.v1.*;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.paging.PageResult;

import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Arrays;

public final class PlatformGrpcMapper {

    private static final int MAX_QUERY = 100;

    private PlatformGrpcMapper() {}

    public static CompanyFilter filter(ListPlatformCompaniesRequest request) {
        String text = request.getQuery().strip();
        if (text.length() > MAX_QUERY) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "query: maxCharactersExceeded(max=" + MAX_QUERY + ")");
        }
        return new CompanyFilter(PageQuery.of(request.getPage(), request.getSize()), text,
            parseOptional(SubscriptionStatus.class, "status", request.getStatus()),
            parseOptional(SubscriptionPlan.class, "plan", request.getPlan()),
            parseOptional(PlatformSituation.class, "situation", request.getSituation()));
    }

    /** {@code null} = all. */
    public static Boolean parseApproved(String result) {
        return switch (result) {
            case "" -> null;
            case "APPROVED" -> true;
            case "DECLINED" -> false;
            default -> throw new ServiceException(ErrorCode.INVALID_ARGUMENT,
                "result: valueNotAllowedList(values=APPROVED, DECLINED)");
        };
    }

    public static LocalDate endsOn(String value) {
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException constant) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "endsOn: invalidDate");
        }
    }

    private static <E extends Enum<E>> E parseOptional(Class<E> type, String field, String value) {
        if (value.isEmpty()) {
            return null;
        }
        return Arrays.stream(type.getEnumConstants()).filter(constant -> constant.name().equals(value)).findFirst()
            .orElseThrow(() -> new ServiceException(ErrorCode.INVALID_ARGUMENT, field + ": valueNotAllowed"));
    }

    public static PlatformSummaryResponse toResponse(Summary summary) {
        var response = PlatformSummaryResponse.newBuilder().setCurrency(SubscriptionProperties.CURRENCY)
            .setExpectedMonthly(summary.expectedMonthly().toPlainString()).setFinishedTrials(summary.finishedTrials())
            .setConvertedTrials(summary.convertedTrials()).setEndingTrials(summary.endingTrials())
            .setFailedRenewals(summary.failedRenewals());
        summary.statuses().forEach((status, companies) -> response.addStatuses(
            PlatformStatusCount.newBuilder().setStatus(status.name()).setCompanies(companies)));
        summary.months().forEach(month -> response.addMonths(PlatformMonth.newBuilder()
            .setMonth(month.month().toString())
            .setNewCompanies(month.newCompanies()).setCancellations(month.cancellations())
            .setCollected(month.collected().setScale(2).toPlainString())));
        return response.build();
    }

    public static ListPlatformCompaniesResponse toCompanies(PageResult<CompanyRow> page) {
        return ListPlatformCompaniesResponse.newBuilder()
            .addAllCompanies(page.items().stream().map(PlatformGrpcMapper::toCompany).toList())
            .setPage(toPageInfo(page)).build();
    }

    public static PlatformCompanyDetailResponse toResponse(CompanyDetail companyDetail) {
        return PlatformCompanyDetailResponse.newBuilder().setCompany(toCompany(companyDetail.company()))
            .setLegalName(companyDetail.company().legalName()).setEmail(companyDetail.company().email())
            .addAllPayments(companyDetail.payments().stream().map(PlatformGrpcMapper::toPayment).toList()).build();
    }

    public static ListPlatformPaymentsResponse toPayments(PageResult<Payment> page) {
        return ListPlatformPaymentsResponse.newBuilder().addAllPayments(page.items().stream()
            .map(payment -> PlatformPayment.newBuilder().setCompanyId(payment.companyId())
                .setCompanyName(payment.companyName())
                .setPayment(toPayment(payment)).build()).toList()).setPage(toPageInfo(page)).build();
    }

    public static ListPlatformAccessesResponse toAccesses(PageResult<Access> page) {
        return ListPlatformAccessesResponse.newBuilder().addAllAccesses(page.items().stream()
            .map(access -> PlatformAccess.newBuilder().setId(access.id().toString())
                .setOccurredAt(toTimestamp(access.occurredAt()))
                .setActorEmail(access.actorEmail()).setAction(access.action().name())
                .setCompanyId(access.companyId() == null ? 0 : access.companyId())
                .setCompanyName(nullToEmpty(access.companyName()))
                .setReason(nullToEmpty(access.reason())).build()).toList()).setPage(toPageInfo(page)).build();
    }

    private static PlatformCompany toCompany(CompanyRow companyRow) {
        var company = PlatformCompany.newBuilder().setCompanyId(companyRow.id()).setName(companyRow.name())
            .setTaxId(companyRow.taxId())
            .setPlan(companyRow.plan().name()).setStatus(companyRow.status().name())
            .setPeriodEnd(toTimestamp(companyRow.periodEnd()))
            .setBlockedAt(toTimestamp(companyRow.blockedAt())).setAutoRenew(companyRow.autoRenew())
            .setFailedRenewals(companyRow.failedRenewals())
            .setActiveUsers(companyRow.activeUsers()).setMaxUsers(companyRow.plan().maxUsers())
            .setAssistantQuestions(companyRow.assistantQuestions())
            .setMaxAssistantQuestions(companyRow.plan().assistantQuestionsPerMonth())
            .setMaxInvoices(companyRow.plan().maxInvoicesPerMonth())
            .setCreatedAt(toTimestamp(companyRow.createdAt())).setComplimentary(companyRow.complimentary())
            .setPaid(companyRow.paid());
        if (companyRow.lastActivity() != null) {
            company.setLastActivity(toTimestamp(companyRow.lastActivity()));
        }
        return company.build();
    }

    private static SubscriptionPayment toPayment(Payment payment) {
        return SubscriptionPayment.newBuilder().setId(payment.id().toString()).setPlan(payment.plan().name())
            .setAmount(payment.amount().toPlainString()).setCurrency(payment.currency()).setApproved(payment.approved())
            .setDeclineReason(nullToEmpty(payment.declineReason())).setCreatedAt(toTimestamp(payment.createdAt()))
            .build();
    }

    private static PageInfo toPageInfo(PageResult<?> page) {
        return PageInfo.newBuilder().setPage(page.page()).setSize(page.size()).setTotalElements(page.totalElements())
            .setTotalPages(page.totalPages()).build();
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static Timestamp toTimestamp(Instant value) {
        return Timestamp.newBuilder().setSeconds(value.getEpochSecond()).setNanos(value.getNano()).build();
    }
}
