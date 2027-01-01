package com.sanigest.gateway.controllers.receivable;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.billing.v1.DeleteOpeningReceivableRequest;
import com.sanigest.contract.billing.v1.DeleteOpeningReceivableResponse;
import com.sanigest.contract.billing.v1.GetCustomerBalancesRequest;
import com.sanigest.contract.billing.v1.GetReceivableRequest;
import com.sanigest.contract.billing.v1.GetReminderScheduleRequest;
import com.sanigest.contract.billing.v1.ImportOpeningReceivablesRequest;
import com.sanigest.contract.billing.v1.ImportOpeningReceivablesResponse;
import com.sanigest.contract.billing.v1.ListCustomerPaymentsRequest;
import com.sanigest.contract.billing.v1.ListReceivablesByCustomerRequest;
import com.sanigest.contract.billing.v1.ListReceivablesRequest;
import com.sanigest.contract.billing.v1.OpeningReceivable;
import com.sanigest.contract.billing.v1.PaymentMethod;
import com.sanigest.contract.billing.v1.ReceivableAging;
import com.sanigest.contract.billing.v1.ReceivableSort;
import com.sanigest.contract.billing.v1.ReceivableStatusFilter;
import com.sanigest.contract.billing.v1.RegisterPaymentRequest;
import com.sanigest.contract.billing.v1.SendCollectionReminderRequest;
import com.sanigest.contract.billing.v1.UpdateReminderScheduleRequest;
import com.sanigest.errors.utils.ImportRows;
import com.sanigest.gateway.dtos.common.AgingPageBody;
import com.sanigest.gateway.dtos.common.ImportResultBody;
import com.sanigest.gateway.dtos.common.PageBody;
import com.sanigest.gateway.dtos.receivable.CustomerAgingBody;
import com.sanigest.gateway.dtos.receivable.CustomerBalanceBody;
import com.sanigest.gateway.dtos.receivable.CustomerPaymentBody;
import com.sanigest.gateway.dtos.receivable.ReceivableBody;
import com.sanigest.gateway.dtos.receivable.ReceivablePageBody;
import com.sanigest.gateway.dtos.receivable.RegisteredPaymentBody;
import com.sanigest.gateway.dtos.receivable.ReminderScheduleBody;
import com.sanigest.gateway.dtos.receivable.SentReminderBody;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.receivable.ReceivableRestMapper;
import com.sanigest.gateway.openapi.ResponseBodyType;
import com.sanigest.gateway.utils.validator.RequestValidator;
import com.sanigest.grpc.billing.ReceivableServiceClient;
import com.sanigest.http.response.ApiResponse;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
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
 * A company's accounts receivable and collections. It neither authenticates nor authorizes: it forwards the
 * {@code Authorization} header to Billing Service, which validates the JWT and requires {@code RECEIVABLES_READ} (list
 * and record; the collection history, also {@code PAYMENTS_READ}) or {@code PAYMENTS_CREATE} (recording a collection).
 * Only the form is validated here: JSON types, required fields, enum values and allowed properties. The service
 * validates amounts, dates, balance and version.
 * <p>
 * The collection requires {@code Idempotency-Key} (UUID): after a 504 the client can repeat it with the same key and
 * gets the already recorded collection, without duplicating it.
 */
@RestController
@RequestMapping("/companies/{companyId}")
public class ReceivableGatewayController {

    static final String LISTED_MESSAGE = "Receivables retrieved";
    static final String AGING_MESSAGE = "Aging retrieved";
    static final String READ_MESSAGE = "Receivable retrieved";
    static final String BALANCES_MESSAGE = "Balances retrieved";
    static final String PAYMENTS_MESSAGE = "Collections retrieved";
    static final String REGISTERED_MESSAGE = "Collection recorded";
    static final String CHECKED_MESSAGE = "File checked";
    static final String IMPORTED_MESSAGE = "Import completed";
    static final String DELETED_MESSAGE = "Opening balance deleted";
    private static final int MAX_REMINDER_DAYS = 10;
    static final String REMINDED_MESSAGE = "Reminder sent";
    static final Set<String> OPENING_PROPERTIES = Set.of("customerTaxId", "customerName", "number", "issueDate", "dueDate", "balance",
        "itbis");
    static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    static final int MAX_QUERY_LENGTH = 100;
    static final Set<String> PAYMENT_PROPERTIES = Set.of("amount", "paymentDate", "method", "account", "reference", "notes",
        "invoiceVersion", "isrWithheld", "itbisWithheld");

    private final ReceivableServiceClient client;

    public ReceivableGatewayController(ReceivableServiceClient client) {
        this.client = client;
    }

    /**
     * Paginated list with {@code summary}; it requires {@code RECEIVABLES_READ}. Filters: {@code search}, {@code status}
     * (PENDING, PARTIAL, PAID, OVERDUE), {@code aging} (CURRENT, D1_30, D31_60, D61_90, D90_PLUS), {@code customerId},
     * {@code from}/{@code to} (YYYY-MM-DD on the due date), {@code includePaid} and {@code sort} ({@code dueDate} by
     * default, {@code -dueDate} or {@code -balance}). Without {@code status}, paid ones are excluded unless
     * {@code includePaid=true}. Read without effects: safe to retry.
     */
    @GetMapping("/receivables")
    @ResponseBodyType(ReceivablePageBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> list(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "page", required = false) String page,
            @RequestParam(value = "size", required = false) String size,
            @RequestParam(value = "search", required = false) String search,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "aging", required = false) String aging,
            @RequestParam(value = "customerId", required = false) String customerId,
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "to", required = false) String to,
            @RequestParam(value = "includePaid", required = false) String includePaid,
            @RequestParam(value = "sort", required = false) String sort) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        String text = search == null ? "" : search.strip();
        if (text.length() > MAX_QUERY_LENGTH) {
            validator.add("search: maxCharactersExceeded(max=" + MAX_QUERY_LENGTH + ")");
        }
        var request = ListReceivablesRequest.newBuilder()
            .setCompanyId(validator.companyId(companyId))
            .setPage(validator.intParam("page", page, 0, RequestValidator.MAX_PAGE, 0))
            .setSize(validator.intParam("size", size, 1, RequestValidator.MAX_SIZE, 0))
            .setQuery(text)
            .setStatus(validator.enumParam("status", status, ReceivableRestMapper::parseStatus,
                ReceivableStatusFilter.RECEIVABLE_STATUS_FILTER_UNSPECIFIED, ReceivableRestMapper.STATUSES))
            .setAging(validator.enumParam("aging", aging, ReceivableRestMapper::parseAging,
                ReceivableAging.RECEIVABLE_AGING_UNSPECIFIED, ReceivableRestMapper.AGINGS))
            .setCustomerId(customerId == null || customerId.isBlank() ? ""
                : validator.requireUuid("customerId", customerId.strip()))
            .setFrom(from == null ? "" : from.strip())
            .setTo(to == null ? "" : to.strip())
            .setIncludePaid(validator.enumParam("includePaid", includePaid, ReceivableRestMapper::parseBoolean,
                Boolean.FALSE, ReceivableRestMapper.BOOLEANS))
            .setSort(validator.enumParam("sort", sort, ReceivableRestMapper::parseSort,
                ReceivableSort.RECEIVABLE_SORT_UNSPECIFIED, ReceivableRestMapper.SORTS))
            .build();
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        return unary("ListReceivables", observer -> client.listReceivables(request, authorization, observer),
            HttpStatus.OK, LISTED_MESSAGE, ReceivableRestMapper::toReceivables);
    }

    /**
     * Aging of balances: one row per customer with a balance, from highest to lowest, and the total in
     * {@code summary}; it requires {@code RECEIVABLES_READ}. Safe to retry.
     */
    @GetMapping("/receivables/by-customer")
    @ResponseBodyType(value = CustomerAgingBody.class, in = AgingPageBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> byCustomer(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "page", required = false) String page,
            @RequestParam(value = "size", required = false) String size) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        var request = ListReceivablesByCustomerRequest.newBuilder()
            .setCompanyId(validator.companyId(companyId))
            .setPage(validator.intParam("page", page, 0, RequestValidator.MAX_PAGE, 0))
            .setSize(validator.intParam("size", size, 1, RequestValidator.MAX_SIZE, 0))
            .build();
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        return unary("ListReceivablesByCustomer",
            observer -> client.listReceivablesByCustomer(request, authorization, observer),
            HttpStatus.OK, AGING_MESSAGE, ReceivableRestMapper::byCustomer);
    }

    /**
     * Outstanding balance of the customers in {@code customerIds} (UUIDs separated by commas, between 1 and 100); it
     * requires {@code RECEIVABLES_READ}. It is the "Balance pendiente" column of the customer list: Customer Service does
     * not know the invoices. A customer without debt, or who does not exist in the company, comes with {@code "0.00"}.
     * Safe to retry.
     */
    @GetMapping("/receivables/customer-balances")
    @ResponseBodyType(value = CustomerBalanceBody.class, in = List.class)
    public Mono<ResponseEntity<ApiResponse<?>>> customerBalances(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "customerIds", required = false) List<String> customerIds) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        var request = GetCustomerBalancesRequest.newBuilder().setCompanyId(validator.companyId(companyId));
        if (customerIds == null || customerIds.isEmpty() || customerIds.size() > RequestValidator.MAX_SIZE) {
            validator.add("customerIds: itemsBetween(min=1|max=" + RequestValidator.MAX_SIZE + ")");
        } else {
            customerIds.forEach(id -> request.addCustomerIds(validator.requireUuid("customerIds", id.strip())));
        }
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        return unary("GetCustomerBalances",
            observer -> client.getCustomerBalances(request.build(), authorization, observer),
            HttpStatus.OK, BALANCES_MESSAGE, ReceivableRestMapper::toBalances);
    }

    /**
     * Collections of {@code customerId} (required), from most recent to oldest, whatever the invoice; it requires
     * {@code RECEIVABLES_READ} and {@code PAYMENTS_READ}. Cash sales have no collection. Safe to retry.
     */
    @GetMapping("/receivables/payments")
    @ResponseBodyType(value = CustomerPaymentBody.class, in = PageBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> customerPayments(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "customerId", required = false) String customerId,
            @RequestParam(value = "page", required = false) String page,
            @RequestParam(value = "size", required = false) String size) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        var request = ListCustomerPaymentsRequest.newBuilder()
            .setCompanyId(validator.companyId(companyId))
            .setCustomerId(validator.requireUuid("customerId", customerId))
            .setPage(validator.intParam("page", page, 0, RequestValidator.MAX_PAGE, 0))
            .setSize(validator.intParam("size", size, 1, RequestValidator.MAX_SIZE, 0))
            .build();
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        return unary("ListCustomerPayments", observer -> client.listCustomerPayments(request, authorization, observer),
            HttpStatus.OK, PAYMENTS_MESSAGE, ReceivableRestMapper::toCustomerPayments);
    }

    /**
     * Record with {@code invoiceVersion} and the collection history; it requires {@code RECEIVABLES_READ}. 404 if the
     * invoice does not exist, is a draft, is cash or the id is not a UUID. Safe to retry.
     */
    @GetMapping("/receivables/{invoiceId}")
    @ResponseBodyType(ReceivableBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> get(@PathVariable("companyId") String companyId,
            @PathVariable("invoiceId") String invoiceId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        var request = GetReceivableRequest.newBuilder()
            .setCompanyId(validator.companyId(companyId))
            .setInvoiceId(invoiceId)
            .build();
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        return unary("GetReceivable", observer -> client.getReceivable(request, authorization, observer),
            HttpStatus.OK, READ_MESSAGE, ReceivableRestMapper::toDetail);
    }

    /**
     * Records a collection of the invoice; it requires {@code PAYMENTS_CREATE}. It answers 201 with the receipt and the
     * new balance, also when the key had already been used (it is the same collection). 409 if the invoice is already
     * paid or if {@code invoiceVersion} is not the current one. {@code isrWithheld} and {@code itbisWithheld} are what
     * the customer withheld, inside {@code amount}; if it is the whole amount, they go without {@code method} or
     * {@code account}.
     */
    @PostMapping("/invoices/{invoiceId}/payments")
    @ResponseBodyType(RegisteredPaymentBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> registerPayment(@PathVariable("companyId") String companyId,
            @PathVariable("invoiceId") String invoiceId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader(value = IDEMPOTENCY_KEY, required = false) String idempotencyKey,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            String key = "";
            if (idempotencyKey == null || idempotencyKey.isBlank()) {
                validator.add(IDEMPOTENCY_KEY + ": required");
            } else {
                key = validator.requireUuid(IDEMPOTENCY_KEY, idempotencyKey.strip());
            }
            validator.onlyAllowed(json, PAYMENT_PROPERTIES);
            String amount = validator.requiredText(json, "amount");
            String paymentDate = validator.requiredText(json, "paymentDate");
            String isrWithheld = validator.optionalText(json, "isrWithheld");
            String itbisWithheld = validator.optionalText(json, "itbisWithheld");
            // With a withholding the collection may be only the certificate, without money: Billing judges whether method and
            // account are missing
            boolean withheld = !isrWithheld.isEmpty() || !itbisWithheld.isEmpty();
            String method = withheld ? validator.optionalText(json, "method") : validator.requiredText(json, "method");
            var request = RegisterPaymentRequest.newBuilder()
                .setCompanyId(validator.companyId(companyId))
                .setInvoiceId(invoiceId)
                .setAmount(amount == null ? "" : amount)
                .setPaymentDate(paymentDate == null ? "" : paymentDate)
                .setMethod(method == null ? PaymentMethod.PAYMENT_METHOD_UNSPECIFIED
                    : validator.enumParam("method", method, ReceivableRestMapper::parseMethod,
                        PaymentMethod.PAYMENT_METHOD_UNSPECIFIED, ReceivableRestMapper.METHODS))
                .setAccountId(withheld ? validator.optionalUuid(json, "account")
                    : validator.requiredUuid(json, "account"))
                .setReference(validator.optionalText(json, "reference"))
                .setNotes(validator.optionalText(json, "notes"))
                .setInvoiceVersion(validator.requiredLong(json, "invoiceVersion"))
                .setIdempotencyKey(key)
                .setIsrWithheld(isrWithheld)
                .setItbisWithheld(itbisWithheld)
                .build();
            if (validator.hasProblems()) {
                return Mono.just(validator.badRequest());
            }
            return unary("RegisterPayment", observer -> client.registerPayment(request, authorization, observer),
                HttpStatus.CREATED, REGISTERED_MESSAGE, ReceivableRestMapper::toRegistered);
        });
    }

    /**
     * Imports a batch of opening balances (Excel read in the browser): {@code rows}, between 1 and 100. All or nothing;
     * it skips those that already exist (same customer and number), so repeating it does not duplicate. With
     * {@code validateOnly} it only checks.
     * It requires {@code RECEIVABLES_MANAGE}.
     */
    @PostMapping("/receivables/opening-balances/import")
    @ResponseBodyType(ImportResultBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> importOpeningBalances(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            var request = ImportOpeningReceivablesRequest.newBuilder()
                .setCompanyId(validator.companyId(companyId))
                .setValidateOnly(validator.optionalBoolean(json, "validateOnly"))
                .addAllRows(validator.importRows(json, ImportRows.MAX, OPENING_PROPERTIES,
                    ReceivableGatewayController::openingReceivable))
                .build();
            if (validator.hasProblems()) {
                return Mono.just(validator.badRequest());
            }
            return unary("ImportOpeningReceivables", observer -> client.importOpeningReceivables(request, authorization, observer),
                HttpStatus.OK, request.getValidateOnly() ? CHECKED_MESSAGE : IMPORTED_MESSAGE,
                (ImportOpeningReceivablesResponse response) -> new ImportResultBody(response.getNewCount(),
                    response.getExistingRowsList()));
        });
    }

    /** The service judges what is required: that way a file gets all its errors together. */
    private static OpeningReceivable openingReceivable(Map<String, Object> row, RequestValidator validator) {
        return OpeningReceivable.newBuilder()
            .setCustomerTaxId(validator.optionalText(row, "customerTaxId"))
            .setCustomerName(validator.optionalText(row, "customerName"))
            .setNumber(validator.optionalText(row, "number"))
            .setIssueDate(validator.optionalText(row, "issueDate"))
            .setDueDate(validator.optionalText(row, "dueDate"))
            .setBalance(validator.optionalText(row, "balance"))
            .setItbis(validator.optionalText(row, "itbis"))
            .build();
    }

    /**
     * Deletes an opening balance without collections; it requires {@code RECEIVABLES_MANAGE}. 404 if it is not an opening
     * balance; 409 if it already has collections.
     */
    @DeleteMapping("/receivables/opening-balances/{invoiceId}")
    @ResponseBodyType(Void.class)
    public Mono<ResponseEntity<ApiResponse<?>>> deleteOpeningBalance(@PathVariable("companyId") String companyId,
            @PathVariable("invoiceId") String invoiceId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        var request = DeleteOpeningReceivableRequest.newBuilder().setCompanyId(validator.companyId(companyId))
            .setInvoiceId(invoiceId).build();
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        return unary("DeleteOpeningReceivable", observer -> client.deleteOpeningReceivable(request, authorization, observer),
            HttpStatus.OK, DELETED_MESSAGE, (DeleteOpeningReceivableResponse response) -> null);
    }

    /**
     * Emails the customer a payment reminder; it requires {@code RECEIVABLES_MANAGE} and the Pro plan. Body:
     * {@code includeOverdue} (optional) adds their other overdue receivables. One a day per receivable: after a 504,
     * repeating it does not send another email.
     */
    @PostMapping("/receivables/{invoiceId}/reminders")
    @ResponseBodyType(SentReminderBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> sendReminder(@PathVariable("companyId") String companyId,
            @PathVariable("invoiceId") String invoiceId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            validator.onlyAllowed(json, Set.of("includeOverdue"));
            var request = SendCollectionReminderRequest.newBuilder().setCompanyId(validator.companyId(companyId))
                .setInvoiceId(invoiceId).setIncludeOverdue(validator.optionalBoolean(json, "includeOverdue")).build();
            if (validator.hasProblems()) {
                return Mono.just(validator.badRequest());
            }
            return unary("SendCollectionReminder", observer -> client.sendCollectionReminder(request, authorization, observer),
                HttpStatus.OK, REMINDED_MESSAGE, ReceivableRestMapper::toReminded);
        });
    }

    /** The company's automatic payment reminders. It requires {@code RECEIVABLES_MANAGE}. */
    @GetMapping("/receivables/reminder-schedule")
    @ResponseBodyType(ReminderScheduleBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> reminderSchedule(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        var request = GetReminderScheduleRequest.newBuilder().setCompanyId(validator.companyId(companyId)).build();
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        return unary("GetReminderSchedule", observer -> client.getReminderSchedule(request, authorization, observer),
            HttpStatus.OK, "Automatic reminders retrieved", ReceivableRestMapper::schedule);
    }

    /** Body: {@code days}, the full list (empty turns them off). Turning them on requires the Pro plan. */
    @PutMapping("/receivables/reminder-schedule")
    @ResponseBodyType(ReminderScheduleBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> updateReminderSchedule(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            validator.onlyAllowed(json, Set.of("days"));
            var request = UpdateReminderScheduleRequest.newBuilder().setCompanyId(validator.companyId(companyId));
            if (json.get("days") instanceof List<?> days && days.size() <= MAX_REMINDER_DAYS
                    && days.stream().allMatch(Integer.class::isInstance)) {
                days.forEach(day -> request.addDays((Integer) day));
            } else {
                validator.add("days: integerListUpTo(max=" + MAX_REMINDER_DAYS + ")");
            }
            if (validator.hasProblems()) {
                return Mono.just(validator.badRequest());
            }
            return unary("UpdateReminderSchedule",
                observer -> client.updateReminderSchedule(request.build(), authorization, observer), HttpStatus.OK,
                "Automatic reminders saved", ReceivableRestMapper::schedule);
        });
    }

    @ExceptionHandler(UnsupportedMediaTypeStatusException.class)
    ResponseEntity<ApiResponse<?>> unsupportedMediaType() {
        return GatewayGrpcCalls.errorResponse(HttpStatus.UNSUPPORTED_MEDIA_TYPE.value(), "Unsupported content type",
            "Content-Type: contentType(type=application|subtype=json)");
    }
}
