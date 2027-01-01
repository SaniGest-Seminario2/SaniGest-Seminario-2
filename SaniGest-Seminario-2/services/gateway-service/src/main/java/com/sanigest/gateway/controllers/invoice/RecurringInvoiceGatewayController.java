package com.sanigest.gateway.controllers.invoice;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.billing.v1.ChangeRecurringInvoiceStatusRequest;
import com.sanigest.contract.billing.v1.CreateRecurringInvoiceRequest;
import com.sanigest.contract.billing.v1.GetRecurringInvoiceRequest;
import com.sanigest.contract.billing.v1.ListRecurringInvoicesRequest;
import com.sanigest.contract.billing.v1.RecurrenceFrequency;
import com.sanigest.contract.billing.v1.RecurringInvoiceInput;
import com.sanigest.contract.billing.v1.RecurringInvoiceStatus;
import com.sanigest.contract.billing.v1.UpdateRecurringInvoiceRequest;
import com.sanigest.gateway.dtos.invoice.RecurringInvoiceBody;
import com.sanigest.gateway.dtos.invoice.RecurringInvoicePageBody;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.invoice.InvoiceRequestMapper;
import com.sanigest.gateway.mappers.invoice.RecurringInvoiceRestMapper;
import com.sanigest.gateway.openapi.ResponseBodyType;
import com.sanigest.gateway.utils.validator.RequestValidator;
import com.sanigest.grpc.billing.RecurringInvoiceServiceClient;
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
 * A company's recurring invoices: like {@link InvoiceGatewayController}, it only validates the form and forwards to Billing
 * Service, which requires {@code INVOICES_READ} (reading) or {@code INVOICES_CREATE} (writing). See
 * docs/recurring-invoice-api.md.
 */
@RestController
@RequestMapping("/companies/{companyId}/recurring-invoices")
public class RecurringInvoiceGatewayController {

    private static final Set<String> PROPERTIES = Set.of("customerId", "frequency", "nextDate", "endDate",
        "creditDays", "notes", "lines", "incomeType");

    private final RecurringInvoiceServiceClient client;

    public RecurringInvoiceGatewayController(RecurringInvoiceServiceClient client) {
        this.client = client;
    }

    /** Paginated list. Filters: {@code search} (customer) and {@code status} (ACTIVE, PAUSED, FINISHED). */
    @GetMapping
    @ResponseBodyType(RecurringInvoicePageBody.class)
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
        var request = ListRecurringInvoicesRequest.newBuilder()
            .setCompanyId(validator.companyId(companyId))
            .setPage(validator.intParam("page", page, 0, RequestValidator.MAX_PAGE, 0))
            .setSize(validator.intParam("size", size, 1, RequestValidator.MAX_SIZE, 0))
            .setQuery(text)
            .setStatus(validator.enumParam("status", status, RecurringInvoiceRestMapper::parseListStatus,
                RecurringInvoiceStatus.RECURRING_INVOICE_STATUS_UNSPECIFIED, RecurringInvoiceRestMapper.LIST_STATUSES))
            .build();
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        return unary("ListRecurringInvoices", observer -> client.listRecurringInvoices(request, authorization, observer),
            HttpStatus.OK, "Recurring invoices retrieved", RecurringInvoiceRestMapper::toPage);
    }

    @GetMapping("/{recurringInvoiceId}")
    @ResponseBodyType(RecurringInvoiceBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> get(@PathVariable("companyId") String companyId,
            @PathVariable("recurringInvoiceId") String recurringInvoiceId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        var request = GetRecurringInvoiceRequest.newBuilder().setCompanyId(validator.companyId(companyId))
            .setRecurringInvoiceId(recurringInvoiceId).build();
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        return unary("GetRecurringInvoice", observer -> client.getRecurringInvoice(request, authorization, observer),
            HttpStatus.OK, "Recurring invoice retrieved", RecurringInvoiceRestMapper::toDetail);
    }

    /** It requires {@code Idempotency-Key}: repeating it with the same key returns the already created one. */
    @PostMapping
    @ResponseBodyType(RecurringInvoiceBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> create(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader(value = RequestValidator.IDEMPOTENCY_KEY, required = false) String idempotencyKey,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            var request = CreateRecurringInvoiceRequest.newBuilder()
                .setRecurringInvoice(parseInput(validator.companyId(companyId), json, validator, Set.of()));
            if (idempotencyKey == null || idempotencyKey.isBlank()) {
                validator.add(RequestValidator.IDEMPOTENCY_KEY + ": required");
            } else {
                request.setIdempotencyKey(validator.requireUuid(RequestValidator.IDEMPOTENCY_KEY,
                    idempotencyKey.strip()));
            }
            if (validator.hasProblems()) {
                return Mono.just(validator.badRequest());
            }
            return unary("CreateRecurringInvoice",
                observer -> client.createRecurringInvoice(request.build(), authorization, observer),
                HttpStatus.CREATED, "Recurring invoice saved", RecurringInvoiceRestMapper::toDetail);
        });
    }

    /** The creation body plus {@code version}. 409 if it is not the current one. */
    @PutMapping("/{recurringInvoiceId}")
    @ResponseBodyType(RecurringInvoiceBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> update(@PathVariable("companyId") String companyId,
            @PathVariable("recurringInvoiceId") String recurringInvoiceId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            var request = UpdateRecurringInvoiceRequest.newBuilder()
                .setRecurringInvoiceId(recurringInvoiceId)
                .setRecurringInvoice(parseInput(validator.companyId(companyId), json, validator, Set.of("version")))
                .setVersion(validator.requiredLong(json, "version"))
                .build();
            if (validator.hasProblems()) {
                return Mono.just(validator.badRequest());
            }
            return unary("UpdateRecurringInvoice",
                observer -> client.updateRecurringInvoice(request, authorization, observer),
                HttpStatus.OK, "Recurring invoice updated", RecurringInvoiceRestMapper::toDetail);
        });
    }

    /** {@code status: PAUSED} to stop invoicing, {@code ACTIVE} to resume; plus {@code version}. */
    @PutMapping("/{recurringInvoiceId}/status")
    @ResponseBodyType(RecurringInvoiceBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> changeStatus(@PathVariable("companyId") String companyId,
            @PathVariable("recurringInvoiceId") String recurringInvoiceId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            validator.onlyAllowed(json, Set.of("status", "version"));
            var request = ChangeRecurringInvoiceStatusRequest.newBuilder()
                .setCompanyId(validator.companyId(companyId))
                .setRecurringInvoiceId(recurringInvoiceId)
                .setVersion(validator.requiredLong(json, "version"))
                .setStatus(validator.requiredEnum(json, "status",
                    RecurringInvoiceRestMapper::parseStatus,
                    RecurringInvoiceStatus.RECURRING_INVOICE_STATUS_UNSPECIFIED, RecurringInvoiceRestMapper.STATUSES))
                .build();
            if (validator.hasProblems()) {
                return Mono.just(validator.badRequest());
            }
            return unary("ChangeRecurringInvoiceStatus",
                observer -> client.changeRecurringInvoiceStatus(request, authorization, observer),
                HttpStatus.OK, "Recurring invoice updated", RecurringInvoiceRestMapper::toDetail);
        });
    }

    private static RecurringInvoiceInput parseInput(long companyId, Map<String, Object> json,
        RequestValidator validator,
            Set<String> extra) {
        var allowed = new HashSet<>(PROPERTIES);
        allowed.addAll(extra);
        validator.onlyAllowed(json, allowed);
        String customerId = validator.requiredText(json, "customerId");
        String nextDate = validator.requiredText(json, "nextDate");
        return RecurringInvoiceInput.newBuilder()
            .setCompanyId(companyId)
            .setCustomerId(customerId == null ? "" : customerId)
            .setFrequency(validator.requiredEnum(json, "frequency",
                RecurringInvoiceRestMapper::parseFrequency, RecurrenceFrequency.RECURRENCE_FREQUENCY_UNSPECIFIED,
                RecurringInvoiceRestMapper.FREQUENCIES))
            .setNextDate(nextDate == null ? "" : nextDate)
            .setEndDate(validator.optionalText(json, "endDate"))
            .setCreditDays(validator.optionalInt(json, "creditDays"))
            .setNotes(validator.optionalText(json, "notes"))
            .setIncomeType(InvoiceRequestMapper.incomeType(validator, json))
            .addAllLines(InvoiceRequestMapper.lineInputs(json, validator))
            .build();
    }

    @ExceptionHandler(UnsupportedMediaTypeStatusException.class)
    ResponseEntity<ApiResponse<?>> unsupportedMediaType() {
        return GatewayGrpcCalls.errorResponse(HttpStatus.UNSUPPORTED_MEDIA_TYPE.value(), "Unsupported content type",
            "Content-Type: contentType(type=application|subtype=json)");
    }
}
