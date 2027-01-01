package com.sanigest.gateway.controllers.invoice;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.billing.v1.GetFiscalSequencesRequest;
import com.sanigest.contract.billing.v1.ResendFiscalVoidRequest;
import com.sanigest.contract.billing.v1.SetElectronicSimulationRequest;
import com.sanigest.contract.billing.v1.SetFiscalSequenceRequest;
import com.sanigest.contract.billing.v1.VoidFiscalRangeRequest;
import com.sanigest.gateway.dtos.invoice.FiscalSequencesBody;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.invoice.InvoiceRestMapper;
import com.sanigest.gateway.openapi.ResponseBodyType;
import com.sanigest.gateway.utils.validator.RequestValidator;
import com.sanigest.grpc.billing.InvoiceServiceClient;
import com.sanigest.http.response.ApiResponse;

import java.util.Map;
import java.util.Set;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import reactor.core.publisher.Mono;

/**
 * Receipt ranges authorized by the DGII (docs/electronic-invoicing.md). Billing Service authorizes:
 * {@code COMPANY_SETTINGS_READ} to query and {@code COMPANY_SETTINGS_UPDATE} to change.
 */
@RestController
@RequestMapping("/companies/{companyId}/fiscal-sequences")
public class FiscalSequenceGatewayController {

    private final InvoiceServiceClient client;

    public FiscalSequenceGatewayController(InvoiceServiceClient client) {
        this.client = client;
    }

    @GetMapping
    @ResponseBodyType(FiscalSequencesBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> get(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        var request = GetFiscalSequencesRequest.newBuilder().setCompanyId(validator.companyId(companyId)).build();
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        return unary("GetFiscalSequences", observer -> client.getFiscalSequences(request, authorization, observer),
            HttpStatus.OK, "Receipt ranges retrieved", InvoiceRestMapper::toSequences);
    }

    /** Only with the simulated provider (404 otherwise): what the DGII will answer to the company's invoices. */
    @PutMapping("/simulation")
    @ResponseBodyType(FiscalSequencesBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> simulate(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            validator.onlyAllowed(json, Set.of("result"));
            String result = validator.requiredText(json, "result");
            var request = SetElectronicSimulationRequest.newBuilder().setCompanyId(validator.companyId(companyId))
                .setResult(result == null ? "" : result).build();
            if (validator.hasProblems()) {
                return Mono.just(validator.badRequest());
            }
            return unary("SetElectronicSimulation",
                observer -> client.setElectronicSimulation(request, authorization, observer),
                HttpStatus.OK, "Simulation updated", InvoiceRestMapper::toSequences);
        });
    }

    /** Loads the authorized range of {@code series}: {@code from}, {@code to} and {@code expiresOn} (optional). */
    @PutMapping("/{series}")
    @ResponseBodyType(FiscalSequencesBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> set(@PathVariable("companyId") String companyId,
            @PathVariable("series") String series,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            validator.onlyAllowed(json, Set.of("from", "to", "expiresOn"));
            var request = SetFiscalSequenceRequest.newBuilder().setCompanyId(validator.companyId(companyId))
                .setSeries(series).setFrom(validator.requiredLong(json, "from"))
                .setTo(validator.requiredLong(json, "to"))
                .setExpiresOn(validator.optionalText(json, "expiresOn")).build();
            if (validator.hasProblems()) {
                return Mono.just(validator.badRequest());
            }
            return unary("SetFiscalSequence", observer -> client.setFiscalSequence(request, authorization, observer),
                HttpStatus.OK, "Range saved", InvoiceRestMapper::toSequences);
        });
    }

    /**
     * Voids unused numbers of {@code series}: {@code from}, {@code to}, {@code reason} and, in the B series, {@code dgiiType}.
     * It cannot be undone.
     */
    @PostMapping("/{series}/voids")
    @ResponseBodyType(FiscalSequencesBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> voidRange(@PathVariable("companyId") String companyId,
            @PathVariable("series") String series,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            validator.onlyAllowed(json, Set.of("from", "to", "reason", "dgiiType"));
            String reason = validator.requiredText(json, "reason");
            var request = VoidFiscalRangeRequest.newBuilder().setCompanyId(validator.companyId(companyId))
                .setSeries(series).setFrom(validator.requiredLong(json, "from"))
                .setTo(validator.requiredLong(json, "to"))
                .setReason(reason == null ? "" : reason).setDgiiType(validator.optionalText(json, "dgiiType")).build();
            if (validator.hasProblems()) {
                return Mono.just(validator.badRequest());
            }
            return unary("VoidFiscalRange", observer -> client.voidFiscalRange(request, authorization, observer),
                HttpStatus.CREATED, "Numbers voided", InvoiceRestMapper::toSequences);
        });
    }

    /** Reports a rejected voiding to the DGII again (409 if it is not rejected). */
    @PostMapping("/voids/{voidId}/resend")
    @ResponseBodyType(FiscalSequencesBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> resendVoid(@PathVariable("companyId") String companyId,
            @PathVariable("voidId") String voidId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        var request = ResendFiscalVoidRequest.newBuilder().setCompanyId(validator.companyId(companyId))
            .setVoidId(voidId)
            .build();
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        return unary("ResendFiscalVoid", observer -> client.resendFiscalVoid(request, authorization, observer),
            HttpStatus.OK, "Void resent to the DGII", InvoiceRestMapper::toSequences);
    }
}
