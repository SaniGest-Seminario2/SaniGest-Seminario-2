package com.sanigest.gateway.controllers;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.billing.v1.ChangeRecurringInvoiceStatusRequest;
import com.sanigest.contract.billing.v1.CreateRecurringInvoiceRequest;
import com.sanigest.contract.billing.v1.GetRecurringInvoiceRequest;
import com.sanigest.contract.billing.v1.ListRecurringInvoicesRequest;
import com.sanigest.contract.billing.v1.RecurrenceFrequency;
import com.sanigest.contract.billing.v1.RecurringInvoiceInput;
import com.sanigest.contract.billing.v1.RecurringInvoiceStatus;
import com.sanigest.contract.billing.v1.UpdateRecurringInvoiceRequest;
import com.sanigest.gateway.dtos.RecurringInvoiceBody;
import com.sanigest.gateway.dtos.RecurringInvoicePageBody;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.InvoiceRequestMapper;
import com.sanigest.gateway.mappers.RecurringInvoiceRestMapper;
import com.sanigest.gateway.openapi.Returns;
import com.sanigest.gateway.utils.RequestShape;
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
    @Returns(RecurringInvoicePageBody.class)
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
        var request = ListRecurringInvoicesRequest.newBuilder()
            .setCompanyId(shape.companyId(companyId))
            .setPage(shape.intParam("page", page, 0, RequestShape.MAX_PAGE, 0))
            .setSize(shape.intParam("size", size, 1, RequestShape.MAX_SIZE, 0))
            .setQuery(text)
            .setStatus(shape.enumParam("status", status, RecurringInvoiceRestMapper::parseListStatus,
                RecurringInvoiceStatus.RECURRING_INVOICE_STATUS_UNSPECIFIED, RecurringInvoiceRestMapper.LIST_STATUSES))
            .build();
        if (shape.hasProblems()) {
            return Mono.just(shape.badRequest());
        }
        return unary("ListRecurringInvoices", observer -> client.listRecurringInvoices(request, authorization, observer),
            HttpStatus.OK, "Facturas recurrentes obtenidas", RecurringInvoiceRestMapper::page);
    }

    @GetMapping("/{recurringInvoiceId}")
    @Returns(RecurringInvoiceBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> get(@PathVariable("companyId") String companyId,
            @PathVariable("recurringInvoiceId") String recurringInvoiceId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        var shape = new RequestShape();
        var request = GetRecurringInvoiceRequest.newBuilder().setCompanyId(shape.companyId(companyId))
            .setRecurringInvoiceId(recurringInvoiceId).build();
        if (shape.hasProblems()) {
            return Mono.just(shape.badRequest());
        }
        return unary("GetRecurringInvoice", observer -> client.getRecurringInvoice(request, authorization, observer),
            HttpStatus.OK, "Factura recurrente obtenida", RecurringInvoiceRestMapper::detail);
    }

    /** It requires {@code Idempotency-Key}: repeating it with the same key returns the already created one. */
    @PostMapping
    @Returns(RecurringInvoiceBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> create(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader(value = RequestShape.IDEMPOTENCY_KEY, required = false) String idempotencyKey,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        return RequestShape.withJsonBody(body, json -> {
            var shape = new RequestShape();
            var request = CreateRecurringInvoiceRequest.newBuilder()
                .setRecurringInvoice(input(shape.companyId(companyId), json, shape, Set.of()));
            if (idempotencyKey == null || idempotencyKey.isBlank()) {
                shape.add(RequestShape.IDEMPOTENCY_KEY + ": Es obligatorio");
            } else {
                request.setIdempotencyKey(shape.uuid(RequestShape.IDEMPOTENCY_KEY, idempotencyKey.strip()));
            }
            if (shape.hasProblems()) {
                return Mono.just(shape.badRequest());
            }
            return unary("CreateRecurringInvoice",
                observer -> client.createRecurringInvoice(request.build(), authorization, observer),
                HttpStatus.CREATED, "Factura recurrente guardada correctamente", RecurringInvoiceRestMapper::detail);
        });
    }

    /** The creation body plus {@code version}. 409 if it is not the current one. */
    @PutMapping("/{recurringInvoiceId}")
    @Returns(RecurringInvoiceBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> update(@PathVariable("companyId") String companyId,
            @PathVariable("recurringInvoiceId") String recurringInvoiceId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        return RequestShape.withJsonBody(body, json -> {
            var shape = new RequestShape();
            var request = UpdateRecurringInvoiceRequest.newBuilder()
                .setRecurringInvoiceId(recurringInvoiceId)
                .setRecurringInvoice(input(shape.companyId(companyId), json, shape, Set.of("version")))
                .setVersion(shape.requiredLong(json, "version"))
                .build();
            if (shape.hasProblems()) {
                return Mono.just(shape.badRequest());
            }
            return unary("UpdateRecurringInvoice",
                observer -> client.updateRecurringInvoice(request, authorization, observer),
                HttpStatus.OK, "Factura recurrente actualizada correctamente", RecurringInvoiceRestMapper::detail);
        });
    }

    /** {@code status: PAUSED} to stop invoicing, {@code ACTIVE} to resume; plus {@code version}. */
    @PutMapping("/{recurringInvoiceId}/status")
    @Returns(RecurringInvoiceBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> changeStatus(@PathVariable("companyId") String companyId,
            @PathVariable("recurringInvoiceId") String recurringInvoiceId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        return RequestShape.withJsonBody(body, json -> {
            var shape = new RequestShape();
            shape.onlyAllowed(json, Set.of("status", "version"));
            var request = ChangeRecurringInvoiceStatusRequest.newBuilder()
                .setCompanyId(shape.companyId(companyId))
                .setRecurringInvoiceId(recurringInvoiceId)
                .setVersion(shape.requiredLong(json, "version"))
                .setStatus(shape.requiredEnum(json, "status",
                    RecurringInvoiceRestMapper::parseStatus,
                    RecurringInvoiceStatus.RECURRING_INVOICE_STATUS_UNSPECIFIED, RecurringInvoiceRestMapper.STATUSES))
                .build();
            if (shape.hasProblems()) {
                return Mono.just(shape.badRequest());
            }
            return unary("ChangeRecurringInvoiceStatus",
                observer -> client.changeRecurringInvoiceStatus(request, authorization, observer),
                HttpStatus.OK, "Factura recurrente actualizada correctamente", RecurringInvoiceRestMapper::detail);
        });
    }

    private static RecurringInvoiceInput input(long companyId, Map<String, Object> json, RequestShape shape,
            Set<String> extra) {
        var allowed = new HashSet<>(PROPERTIES);
        allowed.addAll(extra);
        shape.onlyAllowed(json, allowed);
        String customerId = shape.requiredText(json, "customerId");
        String nextDate = shape.requiredText(json, "nextDate");
        return RecurringInvoiceInput.newBuilder()
            .setCompanyId(companyId)
            .setCustomerId(customerId == null ? "" : customerId)
            .setFrequency(shape.requiredEnum(json, "frequency",
                RecurringInvoiceRestMapper::parseFrequency, RecurrenceFrequency.RECURRENCE_FREQUENCY_UNSPECIFIED,
                RecurringInvoiceRestMapper.FREQUENCIES))
            .setNextDate(nextDate == null ? "" : nextDate)
            .setEndDate(shape.optionalText(json, "endDate"))
            .setCreditDays(shape.optionalInt(json, "creditDays"))
            .setNotes(shape.optionalText(json, "notes"))
            .setIncomeType(InvoiceRequestMapper.incomeType(shape, json))
            .addAllLines(InvoiceRequestMapper.lineInputs(json, shape))
            .build();
    }

    @ExceptionHandler(UnsupportedMediaTypeStatusException.class)
    ResponseEntity<ApiResponse<?>> unsupportedMediaType() {
        return GatewayGrpcCalls.error(HttpStatus.UNSUPPORTED_MEDIA_TYPE.value(), "Tipo de contenido no soportado",
            "Content-Type: Debe ser application/json");
    }
}
