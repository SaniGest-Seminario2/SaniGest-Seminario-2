package com.sanigest.gateway.controllers;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.billing.v1.GetFiscalSequencesRequest;
import com.sanigest.contract.billing.v1.ResendFiscalVoidRequest;
import com.sanigest.contract.billing.v1.SetElectronicSimulationRequest;
import com.sanigest.contract.billing.v1.SetFiscalSequenceRequest;
import com.sanigest.contract.billing.v1.VoidFiscalRangeRequest;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.InvoiceRestMapper;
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
 * Rangos de comprobantes autorizados por la DGII (docs/electronic-invoicing.md). Billing Service autoriza:
 * {@code COMPANY_SETTINGS_READ} para consultar y {@code COMPANY_SETTINGS_UPDATE} para cambiar.
 */
@RestController
@RequestMapping("/companies/{companyId}/fiscal-sequences")
public class FiscalSequenceGatewayController {

    private final InvoiceServiceClient client;

    public FiscalSequenceGatewayController(InvoiceServiceClient client) {
        this.client = client;
    }

    @GetMapping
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

    /** Solo con el proveedor simulado (404 si no): qué responderá la DGII a las facturas de la empresa. */
    @PutMapping("/simulation")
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

    /** Carga el rango autorizado de {@code series}: {@code from}, {@code to} y {@code expiresOn} (opcional). */
    @PutMapping("/{series}")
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
     * Anula números sin usar de {@code series}: {@code from}, {@code to}, {@code reason} y, en la serie B, {@code dgiiType}. No
     * se deshace.
     */
    @PostMapping("/{series}/voids")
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

    /** Vuelve a comunicar a la DGII una anulación rechazada (409 si no lo está). */
    @PostMapping("/voids/{voidId}/resend")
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
