package com.sanigest.gateway.controllers;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.purchasing.v1.GetReceivedInvoiceRequest;
import com.sanigest.contract.purchasing.v1.ListReceivedInvoicesRequest;
import com.sanigest.contract.purchasing.v1.ReceivedInvoiceStatus;
import com.sanigest.contract.purchasing.v1.RespondReceivedInvoiceRequest;
import com.sanigest.contract.purchasing.v1.SimulateReceivedInvoiceRequest;
import com.sanigest.contract.purchasing.v1.SimulatedInvoiceKind;
import com.sanigest.gateway.dtos.ReceivedInvoiceBody;
import com.sanigest.gateway.dtos.ReceivedInvoicePageBody;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.ReceivedInvoiceRestMapper;
import com.sanigest.gateway.openapi.Returns;
import com.sanigest.gateway.utils.RequestShape;
import com.sanigest.grpc.purchasing.ReceivedInvoiceServiceClient;
import com.sanigest.http.response.ApiResponse;

import java.util.Map;
import java.util.Set;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.UnsupportedMediaTypeStatusException;

import reactor.core.publisher.Mono;

/**
 * Electronic invoices received from suppliers (docs/received-invoice-api.md). It only validates the form: Purchasing
 * Service authenticates, authorizes and applies the rules.
 */
@RestController
@RequestMapping("/companies/{companyId}/received-invoices")
public class ReceivedInvoiceGatewayController {

    static final String LISTED_MESSAGE = "Received invoices retrieved";
    static final String READ_MESSAGE = "Received invoice retrieved";
    static final String RESPONDED_MESSAGE = "Answer recorded";
    static final String SIMULATED_MESSAGE = "Invoice received";
    static final Set<String> RESPONSE_PROPERTIES = Set.of("decision", "reason");
    static final Set<String> SIMULATION_PROPERTIES = Set.of("supplierId", "kind");

    private final ReceivedInvoiceServiceClient client;

    public ReceivedInvoiceGatewayController(ReceivedInvoiceServiceClient client) {
        this.client = client;
    }

    @GetMapping
    @Returns(ReceivedInvoicePageBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> list(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "page", required = false) String page,
            @RequestParam(value = "size", required = false) String size,
            @RequestParam(value = "search", required = false) String search,
            @RequestParam(value = "status", required = false) String status) {
        if (RequestShape.missing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticated());
        var shape = new RequestShape();
        String text = search == null ? "" : search.strip();
        if (text.length() > RequestShape.MAX_QUERY_LENGTH) {
            shape.add("search: maxCharactersExceeded(max=" + RequestShape.MAX_QUERY_LENGTH + ")");
        }
        var request = ListReceivedInvoicesRequest.newBuilder()
            .setCompanyId(shape.companyId(companyId))
            .setPage(shape.intParam("page", page, 0, RequestShape.MAX_PAGE, 0))
            .setSize(shape.intParam("size", size, 1, RequestShape.MAX_SIZE, 0))
            .setQuery(text)
            .setStatus(shape.enumParam("status", status, ReceivedInvoiceRestMapper::parseStatus,
                ReceivedInvoiceStatus.RECEIVED_INVOICE_STATUS_UNSPECIFIED, ReceivedInvoiceRestMapper.STATUSES))
            .build();
        if (shape.hasProblems()) return Mono.just(shape.badRequest());
        return unary("ListReceivedInvoices", observer -> client.listReceivedInvoices(request, authorization, observer),
            HttpStatus.OK, LISTED_MESSAGE, ReceivedInvoiceRestMapper::page);
    }

    @GetMapping("/{id}")
    @Returns(ReceivedInvoiceBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> get(@PathVariable("companyId") String companyId,
            @PathVariable("id") String id,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestShape.missing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticated());
        var shape = new RequestShape();
        var request = GetReceivedInvoiceRequest.newBuilder().setCompanyId(shape.companyId(companyId)).setId(id).build();
        if (shape.hasProblems()) return Mono.just(shape.badRequest());
        return unary("GetReceivedInvoice", observer -> client.getReceivedInvoice(request, authorization, observer),
            HttpStatus.OK, READ_MESSAGE, ReceivedInvoiceRestMapper::invoice);
    }

    /** {@code decision}: APPROVED or REJECTED, the latter with {@code reason}. 409 if it was already answered. */
    @PostMapping("/{id}/response")
    @Returns(ReceivedInvoiceBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> respond(@PathVariable("companyId") String companyId,
            @PathVariable("id") String id,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestShape.missing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticated());
        return RequestShape.withJsonBody(body, json -> {
            var shape = new RequestShape();
            shape.onlyAllowed(json, RESPONSE_PROPERTIES);
            String decision = shape.requiredText(json, "decision");
            var request = RespondReceivedInvoiceRequest.newBuilder()
                .setCompanyId(shape.companyId(companyId))
                .setId(id)
                .setDecision(decision == null ? ReceivedInvoiceStatus.RECEIVED_INVOICE_STATUS_UNSPECIFIED
                    : shape.enumParam("decision", decision, ReceivedInvoiceRestMapper::parseDecision,
                        ReceivedInvoiceStatus.RECEIVED_INVOICE_STATUS_UNSPECIFIED, ReceivedInvoiceRestMapper.DECISIONS))
                .setReason(shape.optionalText(json, "reason"))
                .build();
            if (shape.hasProblems()) return Mono.just(shape.badRequest());
            return unary("RespondReceivedInvoice",
                observer -> client.respondReceivedInvoice(request, authorization, observer),
                HttpStatus.OK, RESPONDED_MESSAGE, ReceivedInvoiceRestMapper::invoice);
        });
    }

    /** Development only (404 in the other environments). Without {@code supplierId}, someone who is not registered issues it. */
    @PostMapping("/simulation")
    @Returns(ReceivedInvoiceBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> simulate(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestShape.missing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticated());
        return RequestShape.withJsonBody(body, json -> {
            var shape = new RequestShape();
            shape.onlyAllowed(json, SIMULATION_PROPERTIES);
            var request = SimulateReceivedInvoiceRequest.newBuilder()
                .setCompanyId(shape.companyId(companyId))
                .setSupplierId(shape.optionalUuid(json, "supplierId"))
                .setKind(shape.enumParam("kind", shape.optionalText(json, "kind"),
                    ReceivedInvoiceRestMapper::parseSimulatedKind, SimulatedInvoiceKind.SIMULATED_INVOICE_KIND_UNSPECIFIED,
                    ReceivedInvoiceRestMapper.SIMULATED_KINDS))
                .build();
            if (shape.hasProblems()) return Mono.just(shape.badRequest());
            return unary("SimulateReceivedInvoice",
                observer -> client.simulateReceivedInvoice(request, authorization, observer),
                HttpStatus.CREATED, SIMULATED_MESSAGE, ReceivedInvoiceRestMapper::invoice);
        });
    }

    @ExceptionHandler(UnsupportedMediaTypeStatusException.class)
    ResponseEntity<ApiResponse<?>> unsupportedMediaType() {
        return GatewayGrpcCalls.error(HttpStatus.UNSUPPORTED_MEDIA_TYPE.value(), "Unsupported content type",
            "Content-Type: contentType(type=application|subtype=json)");
    }
}
