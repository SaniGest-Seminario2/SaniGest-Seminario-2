package com.sanigest.gateway.controllers;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.analytics.v1.AnalyticsRangeRequest;
import com.sanigest.contract.analytics.v1.IncomeStatementResponse;
import com.sanigest.contract.billing.v1.CashFlowRequest;
import com.sanigest.contract.billing.v1.CashFlowResponse;
import com.sanigest.gateway.dtos.ReportBodies;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.ReportRestMapper;
import com.sanigest.gateway.openapi.Returns;
import com.sanigest.gateway.utils.RequestShape;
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

    static final String INCOME_STATEMENT_MESSAGE = "Estado de resultados obtenido";
    static final String CASH_FLOW_MESSAGE = "Flujo de efectivo obtenido";

    private final AnalyticsServiceClient analytics;
    private final MovementServiceClient movements;

    public ReportGatewayController(AnalyticsServiceClient analytics, MovementServiceClient movements) {
        this.analytics = analytics;
        this.movements = movements;
    }

    /** Sales, cost and expenses from Analytics, plus the other income and expenses from Billing in that same range. */
    @GetMapping("/income-statement")
    @Returns(ReportBodies.IncomeStatement.class)
    public Mono<ResponseEntity<ApiResponse<?>>> incomeStatement(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "to", required = false) String to) {
        if (RequestShape.missing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticated());
        var shape = new RequestShape();
        var request = range(shape, companyId, from, to);
        if (shape.hasProblems()) return Mono.just(shape.badRequest());
        return GatewayGrpcCalls.<IncomeStatementResponse, CashFlowResponse>unary("GetIncomeStatement",
            observer -> analytics.getIncomeStatement(AnalyticsRangeRequest.newBuilder()
                .setCompanyId(request.getCompanyId()).setFrom(request.getFrom()).setTo(request.getTo()).build(),
                authorization, observer),
            (statement, observer) -> movements.getCashFlow(request, authorization, observer),
            INCOME_STATEMENT_MESSAGE, ReportRestMapper::incomeStatement);
    }

    @GetMapping("/cash-flow")
    @Returns(ReportBodies.CashFlow.class)
    public Mono<ResponseEntity<ApiResponse<?>>> cashFlow(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "to", required = false) String to) {
        if (RequestShape.missing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticated());
        var shape = new RequestShape();
        var request = range(shape, companyId, from, to);
        if (shape.hasProblems()) return Mono.just(shape.badRequest());
        return unary("GetCashFlow", observer -> movements.getCashFlow(request, authorization, observer),
            HttpStatus.OK, CASH_FLOW_MESSAGE, (CashFlowResponse flow) -> ReportRestMapper.cashFlow(request, flow));
    }

    private static CashFlowRequest range(RequestShape shape, String companyId, String from, String to) {
        return CashFlowRequest.newBuilder().setCompanyId(shape.companyId(companyId))
            .setFrom(required(shape, "from", from)).setTo(required(shape, "to", to)).build();
    }

    private static String required(RequestShape shape, String field, String value) {
        if (value != null && !value.isBlank()) return value.strip();
        shape.add(field + ": Es obligatorio");
        return "";
    }
}
