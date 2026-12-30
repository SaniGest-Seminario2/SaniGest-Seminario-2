package com.sanigest.gateway.controllers;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.billing.v1.GetFiscalSequencesRequest;
import com.sanigest.contract.billing.v1.ResendFiscalVoidRequest;
import com.sanigest.contract.billing.v1.SetElectronicSimulationRequest;
import com.sanigest.contract.billing.v1.SetFiscalSequenceRequest;
import com.sanigest.contract.billing.v1.VoidFiscalRangeRequest;
import com.sanigest.gateway.dtos.FiscalSequencesBody;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.InvoiceRestMapper;
import com.sanigest.gateway.openapi.Returns;
import com.sanigest.gateway.utils.RequestShape;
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
    @Returns(FiscalSequencesBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> get(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        var shape = new RequestShape();
        var request = GetFiscalSequencesRequest.newBuilder().setCompanyId(shape.companyId(companyId)).build();
        if (shape.hasProblems()) {
            return Mono.just(shape.badRequest());
        }
        return unary("GetFiscalSequences", observer -> client.getFiscalSequences(request, authorization, observer),
            HttpStatus.OK, "Comprobantes obtenidos", InvoiceRestMapper::sequences);
    }

    /** Only with the simulated provider (404 otherwise): what the DGII will answer to the company's invoices. */
    @PutMapping("/simulation")
    @Returns(FiscalSequencesBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> simulate(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        return RequestShape.withJsonBody(body, json -> {
            var shape = new RequestShape();
            shape.onlyAllowed(json, Set.of("result"));
            String result = shape.requiredText(json, "result");
            var request = SetElectronicSimulationRequest.newBuilder().setCompanyId(shape.companyId(companyId))
                .setResult(result == null ? "" : result).build();
            if (shape.hasProblems()) {
                return Mono.just(shape.badRequest());
            }
            return unary("SetElectronicSimulation",
                observer -> client.setElectronicSimulation(request, authorization, observer),
                HttpStatus.OK, "Simulación actualizada", InvoiceRestMapper::sequences);
        });
    }

    /** Loads the authorized range of {@code series}: {@code from}, {@code to} and {@code expiresOn} (optional). */
    @PutMapping("/{series}")
    @Returns(FiscalSequencesBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> set(@PathVariable("companyId") String companyId,
            @PathVariable("series") String series,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        return RequestShape.withJsonBody(body, json -> {
            var shape = new RequestShape();
            shape.onlyAllowed(json, Set.of("from", "to", "expiresOn"));
            var request = SetFiscalSequenceRequest.newBuilder().setCompanyId(shape.companyId(companyId))
                .setSeries(series).setFrom(shape.requiredLong(json, "from")).setTo(shape.requiredLong(json, "to"))
                .setExpiresOn(shape.optionalText(json, "expiresOn")).build();
            if (shape.hasProblems()) {
                return Mono.just(shape.badRequest());
            }
            return unary("SetFiscalSequence", observer -> client.setFiscalSequence(request, authorization, observer),
                HttpStatus.OK, "Rango guardado", InvoiceRestMapper::sequences);
        });
    }

    /**
     * Voids unused numbers of {@code series}: {@code from}, {@code to}, {@code reason} and, in the B series, {@code dgiiType}.
     * It cannot be undone.
     */
    @PostMapping("/{series}/voids")
    @Returns(FiscalSequencesBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> voidRange(@PathVariable("companyId") String companyId,
            @PathVariable("series") String series,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        return RequestShape.withJsonBody(body, json -> {
            var shape = new RequestShape();
            shape.onlyAllowed(json, Set.of("from", "to", "reason", "dgiiType"));
            String reason = shape.requiredText(json, "reason");
            var request = VoidFiscalRangeRequest.newBuilder().setCompanyId(shape.companyId(companyId))
                .setSeries(series).setFrom(shape.requiredLong(json, "from")).setTo(shape.requiredLong(json, "to"))
                .setReason(reason == null ? "" : reason).setDgiiType(shape.optionalText(json, "dgiiType")).build();
            if (shape.hasProblems()) {
                return Mono.just(shape.badRequest());
            }
            return unary("VoidFiscalRange", observer -> client.voidFiscalRange(request, authorization, observer),
                HttpStatus.CREATED, "Números anulados", InvoiceRestMapper::sequences);
        });
    }

    /** Reports a rejected voiding to the DGII again (409 if it is not rejected). */
    @PostMapping("/voids/{voidId}/resend")
    @Returns(FiscalSequencesBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> resendVoid(@PathVariable("companyId") String companyId,
            @PathVariable("voidId") String voidId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        var shape = new RequestShape();
        var request = ResendFiscalVoidRequest.newBuilder().setCompanyId(shape.companyId(companyId)).setVoidId(voidId)
            .build();
        if (shape.hasProblems()) {
            return Mono.just(shape.badRequest());
        }
        return unary("ResendFiscalVoid", observer -> client.resendFiscalVoid(request, authorization, observer),
            HttpStatus.OK, "Anulación reenviada a la DGII", InvoiceRestMapper::sequences);
    }
}
