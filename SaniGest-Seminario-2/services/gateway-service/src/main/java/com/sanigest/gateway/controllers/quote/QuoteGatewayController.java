package com.sanigest.gateway.controllers.quote;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.billing.v1.ChangeQuoteStatusRequest;
import com.sanigest.contract.billing.v1.ConvertQuoteRequest;
import com.sanigest.contract.billing.v1.CreateQuoteRequest;
import com.sanigest.contract.billing.v1.GetQuoteRequest;
import com.sanigest.contract.billing.v1.ListQuotesRequest;
import com.sanigest.contract.billing.v1.QuoteInput;
import com.sanigest.contract.billing.v1.QuoteStatus;
import com.sanigest.contract.billing.v1.UpdateQuoteRequest;
import com.sanigest.gateway.controllers.invoice.InvoiceGatewayController;
import com.sanigest.gateway.dtos.quote.QuoteBody;
import com.sanigest.gateway.dtos.quote.QuotePageBody;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.invoice.InvoiceRequestMapper;
import com.sanigest.gateway.mappers.quote.QuoteRestMapper;
import com.sanigest.gateway.openapi.ResponseBodyType;
import com.sanigest.gateway.utils.validator.RequestValidator;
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
    @ResponseBodyType(QuotePageBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> list(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "page", required = false) String page,
            @RequestParam(value = "size", required = false) String size,
            @RequestParam(value = "search", required = false) String search,
            @RequestParam(value = "status", required = false) String status) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        String text = search == null ? "" : search.strip();
        if (text.length() > RequestValidator.MAX_QUERY_LENGTH) {
            validator.add("search: maxCharactersExceeded(max=" + RequestValidator.MAX_QUERY_LENGTH + ")");
        }
        var request = ListQuotesRequest.newBuilder()
            .setCompanyId(validator.companyId(companyId))
            .setPage(validator.intParam("page", page, 0, RequestValidator.MAX_PAGE, 0))
            .setSize(validator.intParam("size", size, 1, RequestValidator.MAX_SIZE, 0))
            .setQuery(text)
            .setStatus(validator.enumParam("status", status, QuoteRestMapper::parseListStatus,
                QuoteStatus.QUOTE_STATUS_UNSPECIFIED, QuoteRestMapper.LIST_STATUSES))
            .build();
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        return unary("ListQuotes", observer -> client.listQuotes(request, authorization, observer),
            HttpStatus.OK, "Quotes retrieved", QuoteRestMapper::toQuotes);
    }

    @GetMapping("/{quoteId}")
    @ResponseBodyType(QuoteBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> get(@PathVariable("companyId") String companyId,
            @PathVariable("quoteId") String quoteId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        var request = GetQuoteRequest.newBuilder().setCompanyId(validator.companyId(companyId)).setQuoteId(quoteId)
            .build();
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        return unary("GetQuote", observer -> client.getQuote(request, authorization, observer),
            HttpStatus.OK, "Quote retrieved", QuoteRestMapper::toDetail);
    }

    /** It requires {@code Idempotency-Key}: repeating it with the same key returns the already created quote. */
    @PostMapping
    @ResponseBodyType(QuoteBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> create(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader(value = RequestValidator.IDEMPOTENCY_KEY, required = false) String idempotencyKey,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            var request = CreateQuoteRequest.newBuilder()
                .setQuote(quoteInput(validator.companyId(companyId), json, validator, Set.of()));
            if (idempotencyKey == null || idempotencyKey.isBlank()) {
                validator.add(RequestValidator.IDEMPOTENCY_KEY + ": required");
            } else {
                request.setIdempotencyKey(validator.requireUuid(RequestValidator.IDEMPOTENCY_KEY,
                    idempotencyKey.strip()));
            }
            if (validator.hasProblems()) {
                return Mono.just(validator.badRequest());
            }
            return unary("CreateQuote", observer -> client.createQuote(request.build(), authorization, observer),
                HttpStatus.CREATED, "Quote saved", QuoteRestMapper::toDetail);
        });
    }

    /** The creation body plus {@code version}. 409 if it is not the current one or if it is rejected or invoiced. */
    @PutMapping("/{quoteId}")
    @ResponseBodyType(QuoteBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> update(@PathVariable("companyId") String companyId,
            @PathVariable("quoteId") String quoteId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            var request = UpdateQuoteRequest.newBuilder()
                .setQuoteId(quoteId)
                .setQuote(quoteInput(validator.companyId(companyId), json, validator, Set.of("version")))
                .setVersion(validator.requiredLong(json, "version"))
                .build();
            if (validator.hasProblems()) {
                return Mono.just(validator.badRequest());
            }
            return unary("UpdateQuote", observer -> client.updateQuote(request, authorization, observer),
                HttpStatus.OK, "Quote updated", QuoteRestMapper::toDetail);
        });
    }

    /** {@code status: REJECTED} if the customer rejected it, {@code OPEN} to reopen it; plus {@code version}. */
    @PutMapping("/{quoteId}/status")
    @ResponseBodyType(QuoteBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> changeStatus(@PathVariable("companyId") String companyId,
            @PathVariable("quoteId") String quoteId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            validator.onlyAllowed(json, Set.of("status", "version"));
            var request = ChangeQuoteStatusRequest.newBuilder()
                .setCompanyId(validator.companyId(companyId))
                .setQuoteId(quoteId)
                .setVersion(validator.requiredLong(json, "version"))
                .setStatus(validator.requiredEnum(json, "status", QuoteRestMapper::parseStatus,
                    QuoteStatus.QUOTE_STATUS_UNSPECIFIED, QuoteRestMapper.STATUSES))
                .build();
            if (validator.hasProblems()) {
                return Mono.just(validator.badRequest());
            }
            return unary("ChangeQuoteStatus", observer -> client.changeQuoteStatus(request, authorization, observer),
                HttpStatus.OK, "Quote updated", QuoteRestMapper::toDetail);
        });
    }

    /**
     * Creates the invoice draft ({@code version} in the body) and answers with the quote and its {@code invoice}.
     * Repeating it returns the same invoice. 409 if it expired, was rejected or changed.
     */
    @PostMapping("/{quoteId}/invoice")
    @ResponseBodyType(QuoteBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> convert(@PathVariable("companyId") String companyId,
            @PathVariable("quoteId") String quoteId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            validator.onlyAllowed(json, Set.of("version"));
            var request = ConvertQuoteRequest.newBuilder()
                .setCompanyId(validator.companyId(companyId))
                .setQuoteId(quoteId)
                .setVersion(validator.requiredLong(json, "version"))
                .build();
            if (validator.hasProblems()) {
                return Mono.just(validator.badRequest());
            }
            return unary("ConvertQuote", observer -> client.convertQuote(request, authorization, observer),
                HttpStatus.OK, "Invoice draft created", QuoteRestMapper::toDetail);
        });
    }

    private static QuoteInput quoteInput(long companyId, Map<String, Object> json, RequestValidator validator,
        Set<String> extra) {
        var allowed = new HashSet<>(PROPERTIES);
        allowed.addAll(extra);
        validator.onlyAllowed(json, allowed);
        String customerId = validator.requiredText(json, "customerId");
        String validUntil = validator.requiredText(json, "validUntil");
        return QuoteInput.newBuilder()
            .setCompanyId(companyId)
            .setCustomerId(customerId == null ? "" : customerId)
            .setValidUntil(validUntil == null ? "" : validUntil)
            .setNotes(validator.optionalText(json, "notes"))
            .addAllLines(InvoiceRequestMapper.lineInputs(json, validator))
            .build();
    }

    @ExceptionHandler(UnsupportedMediaTypeStatusException.class)
    ResponseEntity<ApiResponse<?>> unsupportedMediaType() {
        return GatewayGrpcCalls.errorResponse(HttpStatus.UNSUPPORTED_MEDIA_TYPE.value(), "Unsupported content type",
            "Content-Type: contentType(type=application|subtype=json)");
    }
}
