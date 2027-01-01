package com.sanigest.gateway.controllers.report;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.analytics.v1.AnalyticsRangeRequest;
import com.sanigest.contract.analytics.v1.IncomeStatementResponse;
import com.sanigest.contract.billing.v1.CashFlowRequest;
import com.sanigest.contract.billing.v1.CashFlowResponse;
import com.sanigest.gateway.dtos.report.ReportBodies;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.report.ReportRestMapper;
import com.sanigest.gateway.openapi.ResponseBodyType;
import com.sanigest.gateway.utils.validator.RequestValidator;
import com.sanigest.grpc.analytics.AnalyticsServiceClient;
import com.sanigest.grpc.billing.MovementServiceClient;
import com.sanigest.http.response.ApiResponse;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import reactor.core.publisher.Mono;

/**
 * Financial reports. It neither authenticates nor authorizes: it forwards the {@code Authorization} header to
 * Analytics Service ({@code REPORTS_READ}) and to Billing Service ({@code FINANCE_READ}). {@code from} and
 * {@code to} are required; the services validate the dates and the range. Reads only. See docs/report-api.md.
 */
@RestController
@RequestMapping("/companies/{companyId}/reports")
public class ReportGatewayController {

    static final String INCOME_STATEMENT_MESSAGE = "Income statement retrieved";
    static final String CASH_FLOW_MESSAGE = "Cash flow retrieved";

    private final AnalyticsServiceClient analytics;
    private final MovementServiceClient movements;

    public ReportGatewayController(AnalyticsServiceClient analytics, MovementServiceClient movements) {
        this.analytics = analytics;
        this.movements = movements;
    }

    /** Sales, cost and expenses from Analytics, plus the other income and expenses from Billing in that same range. */
    @GetMapping("/income-statement")
    @ResponseBodyType(ReportBodies.IncomeStatement.class)
    public Mono<ResponseEntity<ApiResponse<?>>> incomeStatement(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "to", required = false) String to) {
        if (RequestValidator.isMissing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        var validator = new RequestValidator();
        var request = parseRange(validator, companyId, from, to);
        if (validator.hasProblems()) return Mono.just(validator.badRequest());
        return GatewayGrpcCalls.<IncomeStatementResponse, CashFlowResponse>unary("GetIncomeStatement",
            observer -> analytics.getIncomeStatement(AnalyticsRangeRequest.newBuilder()
                .setCompanyId(request.getCompanyId()).setFrom(request.getFrom()).setTo(request.getTo()).build(),
                authorization, observer),
            (statement, observer) -> movements.getCashFlow(request, authorization, observer),
            INCOME_STATEMENT_MESSAGE, ReportRestMapper::incomeStatement);
    }

    @GetMapping("/cash-flow")
    @ResponseBodyType(ReportBodies.CashFlow.class)
    public Mono<ResponseEntity<ApiResponse<?>>> cashFlow(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "to", required = false) String to) {
        if (RequestValidator.isMissing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        var validator = new RequestValidator();
        var request = parseRange(validator, companyId, from, to);
        if (validator.hasProblems()) return Mono.just(validator.badRequest());
        return unary("GetCashFlow", observer -> movements.getCashFlow(request, authorization, observer),
            HttpStatus.OK, CASH_FLOW_MESSAGE, (CashFlowResponse flow) -> ReportRestMapper.cashFlow(request, flow));
    }

    private static CashFlowRequest parseRange(RequestValidator validator, String companyId, String from, String to) {
        return CashFlowRequest.newBuilder().setCompanyId(validator.companyId(companyId))
            .setFrom(requireText(validator, "from", from)).setTo(requireText(validator, "to", to)).build();
    }

    private static String requireText(RequestValidator validator, String field, String value) {
        if (value != null && !value.isBlank()) return value.strip();
        validator.add(field + ": required");
        return "";
    }
}
