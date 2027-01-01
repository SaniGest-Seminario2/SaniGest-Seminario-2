package com.sanigest.gateway.controllers.company;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.company.v1.CloseMonthRequest;
import com.sanigest.contract.company.v1.GetMonthClosingRequest;
import com.sanigest.contract.company.v1.ReopenMonthRequest;
import com.sanigest.gateway.dtos.company.MonthClosingBody;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.company.MonthClosingRestMapper;
import com.sanigest.gateway.openapi.ResponseBodyType;
import com.sanigest.gateway.utils.validator.RequestValidator;
import com.sanigest.grpc.company.CompanyServiceClient;
import com.sanigest.http.response.ApiResponse;

import java.util.Map;
import java.util.Set;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import reactor.core.publisher.Mono;

/**
 * Month close (docs/month-close.md). It neither authenticates nor authorizes: it forwards the {@code Authorization}
 * header to Company Service, which requires {@code FINANCE_READ} to see it, {@code MONTHS_CLOSE} to close and
 * {@code MONTHS_REOPEN} to reopen. Only the form is validated here. Writes are not retried: repeating an already
 * applied one is 409.
 */
@RestController
@RequestMapping("/companies/{companyId}/month-closing")
public class MonthClosingGatewayController {

    private final CompanyServiceClient client;

    public MonthClosingGatewayController(CompanyServiceClient client) {
        this.client = client;
    }

    @GetMapping
    @ResponseBodyType(MonthClosingBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> get(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestValidator.isMissing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        var validator = new RequestValidator();
        long id = validator.companyId(companyId);
        if (validator.hasProblems()) return Mono.just(validator.badRequest());
        var request = GetMonthClosingRequest.newBuilder().setCompanyId(id).build();
        return unary("GetMonthClosing", observer -> client.getMonthClosing(request, authorization, observer),
            HttpStatus.OK, "Month closing retrieved", MonthClosingRestMapper::toClosing);
    }

    /** Body: {@code {month}}, YYYY-MM. */
    @PostMapping("/close")
    @ResponseBodyType(MonthClosingBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> close(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            validator.onlyAllowed(json, Set.of("month"));
            long id = validator.companyId(companyId);
            String month = validator.requiredText(json, "month");
            if (validator.hasProblems()) return Mono.just(validator.badRequest());
            var request = CloseMonthRequest.newBuilder().setCompanyId(id).setMonth(month).build();
            return unary("CloseMonth", observer -> client.closeMonth(request, authorization, observer),
                HttpStatus.OK, "Month closed", MonthClosingRestMapper::toClosing);
        });
    }

    /** Body: {@code {month, reason}}. */
    @PostMapping("/reopen")
    @ResponseBodyType(MonthClosingBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> reopen(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            validator.onlyAllowed(json, Set.of("month", "reason"));
            long id = validator.companyId(companyId);
            String month = validator.requiredText(json, "month");
            String reason = validator.requiredText(json, "reason");
            if (validator.hasProblems()) return Mono.just(validator.badRequest());
            var request = ReopenMonthRequest.newBuilder().setCompanyId(id).setMonth(month).setReason(reason).build();
            return unary("ReopenMonth", observer -> client.reopenMonth(request, authorization, observer),
                HttpStatus.OK, "Mes reabierto", MonthClosingRestMapper::toClosing);
        });
    }
}
