package com.sanigest.gateway.controllers;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.billing.v1.ChangeQuoteStatusRequest;
import com.sanigest.contract.billing.v1.ConvertQuoteRequest;
import com.sanigest.contract.billing.v1.CreateQuoteRequest;
import com.sanigest.contract.billing.v1.GetQuoteRequest;
import com.sanigest.contract.billing.v1.ListQuotesRequest;
import com.sanigest.contract.billing.v1.QuoteInput;
import com.sanigest.contract.billing.v1.QuoteStatus;
import com.sanigest.contract.billing.v1.UpdateQuoteRequest;
import com.sanigest.gateway.dtos.QuoteBody;
import com.sanigest.gateway.dtos.QuotePageBody;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.InvoiceRequestMapper;
import com.sanigest.gateway.mappers.QuoteRestMapper;
import com.sanigest.gateway.openapi.Returns;
import com.sanigest.gateway.utils.RequestShape;
import com.sanigest.grpc.billing.QuoteServiceClient;
import com.sanigest.http.response.ApiResponse;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.UnsupportedMediaTypeStatusException;

import reactor.core.publisher.Mono;

/**
 * A company's quotes: like {@link InvoiceGatewayController}, it only validates the form and forwards to Billing Service,
 * which requires {@code INVOICES_READ} (reading) or {@code INVOICES_CREATE} (writing). See docs/quote-api.md.
 */
@RestController
@RequestMapping("/companies/{companyId}/quotes")
public class QuoteGatewayController {

    private static final Set<String> PROPERTIES = Set.of("customerId", "validUntil", "notes", "lines");

    private final QuoteServiceClient client;

    public QuoteGatewayController(QuoteServiceClient client) {
        this.client = client;
    }

    /** Paginated list. Filters: {@code search} (number or customer) and {@code status} (OPEN, EXPIRED, REJECTED, INVOICED). */
    @GetMapping
    @Returns(QuotePageBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> list(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "page", required = false) String page,
            @RequestParam(value = "size", required = false) String size,
            @RequestParam(value = "search", required = false) String search,
            @RequestParam(value = "status", required = false) String status) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        var shape = new RequestShape();
        String text = search == null ? "" : search.strip();
        if (text.length() > RequestShape.MAX_QUERY_LENGTH) {
            shape.add("search: No debe superar " + RequestShape.MAX_QUERY_LENGTH + " caracteres");
        }
        var request = ListQuotesRequest.newBuilder()
            .setCompanyId(shape.companyId(companyId))
            .setPage(shape.intParam("page", page, 0, RequestShape.MAX_PAGE, 0))
            .setSize(shape.intParam("size", size, 1, RequestShape.MAX_SIZE, 0))
            .setQuery(text)
            .setStatus(shape.enumParam("status", status, QuoteRestMapper::parseListStatus,
                QuoteStatus.QUOTE_STATUS_UNSPECIFIED, QuoteRestMapper.LIST_STATUSES))
            .build();
        if (shape.hasProblems()) {
            return Mono.just(shape.badRequest());
        }
        return unary("ListQuotes", observer -> client.listQuotes(request, authorization, observer),
            HttpStatus.OK, "Cotizaciones obtenidas", QuoteRestMapper::quotes);
    }

    @GetMapping("/{quoteId}")
    @Returns(QuoteBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> get(@PathVariable("companyId") String companyId,
            @PathVariable("quoteId") String quoteId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        var shape = new RequestShape();
        var request = GetQuoteRequest.newBuilder().setCompanyId(shape.companyId(companyId)).setQuoteId(quoteId).build();
        if (shape.hasProblems()) {
            return Mono.just(shape.badRequest());
        }
        return unary("GetQuote", observer -> client.getQuote(request, authorization, observer),
            HttpStatus.OK, "Cotización obtenida", QuoteRestMapper::detail);
    }

    /** It requires {@code Idempotency-Key}: repeating it with the same key returns the already created quote. */
    @PostMapping
    @Returns(QuoteBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> create(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader(value = RequestShape.IDEMPOTENCY_KEY, required = false) String idempotencyKey,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        return RequestShape.withJsonBody(body, json -> {
            var shape = new RequestShape();
            var request = CreateQuoteRequest.newBuilder()
                .setQuote(quoteInput(shape.companyId(companyId), json, shape, Set.of()));
            if (idempotencyKey == null || idempotencyKey.isBlank()) {
                shape.add(RequestShape.IDEMPOTENCY_KEY + ": Es obligatorio");
            } else {
                request.setIdempotencyKey(shape.uuid(RequestShape.IDEMPOTENCY_KEY, idempotencyKey.strip()));
            }
            if (shape.hasProblems()) {
                return Mono.just(shape.badRequest());
            }
            return unary("CreateQuote", observer -> client.createQuote(request.build(), authorization, observer),
                HttpStatus.CREATED, "Cotización guardada correctamente", QuoteRestMapper::detail);
        });
    }

    /** The creation body plus {@code version}. 409 if it is not the current one or if it is rejected or invoiced. */
    @PutMapping("/{quoteId}")
    @Returns(QuoteBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> update(@PathVariable("companyId") String companyId,
            @PathVariable("quoteId") String quoteId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        return RequestShape.withJsonBody(body, json -> {
            var shape = new RequestShape();
            var request = UpdateQuoteRequest.newBuilder()
                .setQuoteId(quoteId)
                .setQuote(quoteInput(shape.companyId(companyId), json, shape, Set.of("version")))
                .setVersion(shape.requiredLong(json, "version"))
                .build();
            if (shape.hasProblems()) {
                return Mono.just(shape.badRequest());
            }
            return unary("UpdateQuote", observer -> client.updateQuote(request, authorization, observer),
                HttpStatus.OK, "Cotización actualizada correctamente", QuoteRestMapper::detail);
        });
    }

    /** {@code status: REJECTED} if the customer rejected it, {@code OPEN} to reopen it; plus {@code version}. */
    @PutMapping("/{quoteId}/status")
    @Returns(QuoteBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> changeStatus(@PathVariable("companyId") String companyId,
            @PathVariable("quoteId") String quoteId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        return RequestShape.withJsonBody(body, json -> {
            var shape = new RequestShape();
            shape.onlyAllowed(json, Set.of("status", "version"));
            var request = ChangeQuoteStatusRequest.newBuilder()
                .setCompanyId(shape.companyId(companyId))
                .setQuoteId(quoteId)
                .setVersion(shape.requiredLong(json, "version"))
                .setStatus(shape.requiredEnum(json, "status", QuoteRestMapper::parseStatus,
                    QuoteStatus.QUOTE_STATUS_UNSPECIFIED, QuoteRestMapper.STATUSES))
                .build();
            if (shape.hasProblems()) {
                return Mono.just(shape.badRequest());
            }
            return unary("ChangeQuoteStatus", observer -> client.changeQuoteStatus(request, authorization, observer),
                HttpStatus.OK, "Cotización actualizada correctamente", QuoteRestMapper::detail);
        });
    }

    /**
     * Creates the invoice draft ({@code version} in the body) and answers with the quote and its {@code invoice}.
     * Repeating it returns the same invoice. 409 if it expired, was rejected or changed.
     */
    @PostMapping("/{quoteId}/invoice")
    @Returns(QuoteBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> convert(@PathVariable("companyId") String companyId,
            @PathVariable("quoteId") String quoteId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        return RequestShape.withJsonBody(body, json -> {
            var shape = new RequestShape();
            shape.onlyAllowed(json, Set.of("version"));
            var request = ConvertQuoteRequest.newBuilder()
                .setCompanyId(shape.companyId(companyId))
                .setQuoteId(quoteId)
                .setVersion(shape.requiredLong(json, "version"))
                .build();
            if (shape.hasProblems()) {
                return Mono.just(shape.badRequest());
            }
            return unary("ConvertQuote", observer -> client.convertQuote(request, authorization, observer),
                HttpStatus.OK, "Borrador de factura creado", QuoteRestMapper::detail);
        });
    }

    private static QuoteInput quoteInput(long companyId, Map<String, Object> json, RequestShape shape, Set<String> extra) {
        var allowed = new HashSet<>(PROPERTIES);
        allowed.addAll(extra);
        shape.onlyAllowed(json, allowed);
        String customerId = shape.requiredText(json, "customerId");
        String validUntil = shape.requiredText(json, "validUntil");
        return QuoteInput.newBuilder()
            .setCompanyId(companyId)
            .setCustomerId(customerId == null ? "" : customerId)
            .setValidUntil(validUntil == null ? "" : validUntil)
            .setNotes(shape.optionalText(json, "notes"))
            .addAllLines(InvoiceRequestMapper.lineInputs(json, shape))
            .build();
    }

    @ExceptionHandler(UnsupportedMediaTypeStatusException.class)
    ResponseEntity<ApiResponse<?>> unsupportedMediaType() {
        return GatewayGrpcCalls.error(HttpStatus.UNSUPPORTED_MEDIA_TYPE.value(), "Tipo de contenido no soportado",
            "Content-Type: Debe ser application/json");
    }
}
