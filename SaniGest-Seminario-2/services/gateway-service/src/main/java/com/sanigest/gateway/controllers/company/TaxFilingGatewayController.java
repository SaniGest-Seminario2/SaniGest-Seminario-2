package com.sanigest.gateway.controllers.company;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.company.v1.GetTaxFilingsRequest;
import com.sanigest.contract.company.v1.MarkTaxFilingRequest;
import com.sanigest.contract.company.v1.UndoTaxFilingRequest;
import com.sanigest.gateway.dtos.company.TaxFilingsBody;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.company.TaxFilingRestMapper;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import reactor.core.publisher.Mono;

/**
 * Returns marked as filed (docs/tax-filings.md). It neither authenticates nor authorizes: it forwards the
 * {@code Authorization} header to Company Service, which requires {@code REPORTS_READ} to see them and
 * {@code REPORTS_EXPORT} to mark them. The service validates the month, the form and the date. Writes are not retried:
 * repeating one is 409.
 */
@RestController
@RequestMapping("/companies/{companyId}/tax-filings")
public class TaxFilingGatewayController {

    private final CompanyServiceClient client;

    public TaxFilingGatewayController(CompanyServiceClient client) {
        this.client = client;
    }

    @GetMapping
    @ResponseBodyType(TaxFilingsBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> get(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "month", required = false) String month) {
        if (RequestValidator.isMissing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        var validator = new RequestValidator();
        long id = validator.companyId(companyId);
        if (month == null || month.isBlank()) validator.add("month: required");
        if (validator.hasProblems()) return Mono.just(validator.badRequest());
        var request = GetTaxFilingsRequest.newBuilder().setCompanyId(id).setMonth(month.strip()).build();
        return unary("GetTaxFilings", observer -> client.getTaxFilings(request, authorization, observer),
            HttpStatus.OK, "Filed returns retrieved", TaxFilingRestMapper::toFilings);
    }

    /** Body: {@code {month, form, filedOn}}. */
    @PostMapping("/mark")
    @ResponseBodyType(TaxFilingsBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> mark(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            validator.onlyAllowed(json, Set.of("month", "form", "filedOn"));
            long id = validator.companyId(companyId);
            String month = validator.requiredText(json, "month");
            String form = validator.requiredText(json, "form");
            String filedOn = validator.requiredText(json, "filedOn");
            if (validator.hasProblems()) return Mono.just(validator.badRequest());
            var request = MarkTaxFilingRequest.newBuilder().setCompanyId(id).setMonth(month).setForm(form)
                .setFiledOn(filedOn).build();
            return unary("MarkTaxFiling", observer -> client.markTaxFiling(request, authorization, observer),
                HttpStatus.OK, "Return marked as filed", TaxFilingRestMapper::toFilings);
        });
    }

    /** Body: {@code {month, form}}. */
    @PostMapping("/undo")
    @ResponseBodyType(TaxFilingsBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> undo(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            validator.onlyAllowed(json, Set.of("month", "form"));
            long id = validator.companyId(companyId);
            String month = validator.requiredText(json, "month");
            String form = validator.requiredText(json, "form");
            if (validator.hasProblems()) return Mono.just(validator.badRequest());
            var request = UndoTaxFilingRequest.newBuilder().setCompanyId(id).setMonth(month).setForm(form).build();
            return unary("UndoTaxFiling", observer -> client.undoTaxFiling(request, authorization, observer),
                HttpStatus.OK, "Filed mark removed", TaxFilingRestMapper::toFilings);
        });
    }
}
