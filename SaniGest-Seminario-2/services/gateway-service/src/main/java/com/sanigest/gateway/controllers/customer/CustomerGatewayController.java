package com.sanigest.gateway.controllers.customer;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.customer.v1.CreateCustomerRequest;
import com.sanigest.contract.customer.v1.CustomerCategory;
import com.sanigest.contract.customer.v1.CustomerSort;
import com.sanigest.contract.customer.v1.CustomerStatus;
import com.sanigest.contract.customer.v1.CustomerType;
import com.sanigest.contract.customer.v1.FiscalReceiptType;
import com.sanigest.contract.customer.v1.GetCustomerRequest;
import com.sanigest.contract.customer.v1.ImportCustomersRequest;
import com.sanigest.contract.customer.v1.ImportCustomersResponse;
import com.sanigest.contract.customer.v1.ListCustomersRequest;
import com.sanigest.contract.customer.v1.PaymentTerm;
import com.sanigest.contract.customer.v1.UpdateCustomerRequest;
import com.sanigest.errors.utils.ImportRows;
import com.sanigest.gateway.dtos.common.ImportResultBody;
import com.sanigest.gateway.dtos.common.PageBody;
import com.sanigest.gateway.dtos.customer.CustomerBody;
import com.sanigest.gateway.dtos.customer.CustomerListItemBody;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.customer.CustomerRestMapper;
import com.sanigest.gateway.openapi.ResponseBodyType;
import com.sanigest.gateway.utils.validator.RequestValidator;
import com.sanigest.grpc.customer.CustomerServiceClient;
import com.sanigest.http.response.ApiResponse;

import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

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
 * A company's customers. It neither authenticates nor authorizes: it forwards the {@code Authorization} header to Customer Service, which
 * validates the JWT, resolves the actor and requires {@code CUSTOMERS_CREATE} (creation), {@code CUSTOMERS_UPDATE} (edit) or
 * {@code CUSTOMERS_READ} (list and record) in the company (Company Service). Only the form is validated here: types, required fields, enum values and allowed properties. The service validates lengths,
 * phone and email format, and the document's check digit.
 * <p>
 * It is not retried: after a 504 the customer may have been recorded and a new attempt with the same document will get
 * 409.
 */
@RestController
@RequestMapping("/companies/{companyId}/customers")
public class CustomerGatewayController {

    static final String CREATED_MESSAGE = "Customer created";
    static final String UPDATED_MESSAGE = "Customer updated";
    static final String LISTED_MESSAGE = "Customers retrieved";
    static final String READ_MESSAGE = "Customer retrieved";
    static final String CHECKED_MESSAGE = "File checked";
    static final String IMPORTED_MESSAGE = "Import completed";
    static final int MAX_QUERY_LENGTH = 100;
    static final Set<String> CREATE_PROPERTIES = Set.of("customerType", "fullName", "taxId", "primaryPhone", "email",
        "secondaryPhone", "address", "province", "municipality", "country", "fiscalReceiptType", "paymentTerm",
        "category", "status", "notes");
    static final Set<String> UPDATE_PROPERTIES = Stream.concat(CREATE_PROPERTIES.stream(), Stream.of("version"))
        .collect(Collectors.toUnmodifiableSet());

    private final CustomerServiceClient client;

    public CustomerGatewayController(CustomerServiceClient client) {
        this.client = client;
    }

    /**
     * Body: {@code customerType} and {@code fullName} required. Defaults: {@code fiscalReceiptType=FINAL_CONSUMER},
     * {@code paymentTerm=CASH}, {@code category=REGULAR}, {@code status=ACTIVE}, {@code country="DO"}.
     */
    @PostMapping
    @ResponseBodyType(CustomerBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> create(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            var request = customerRequest(validator.companyId(companyId), json, validator);
            validator.onlyAllowed(json, CREATE_PROPERTIES);
            if (validator.hasProblems()) {
                return Mono.just(validator.badRequest());
            }
            return unary("CreateCustomer", observer -> client.createCustomer(request, authorization, observer),
                HttpStatus.CREATED, CREATED_MESSAGE, CustomerRestMapper::toCustomer);
        });
    }

    /**
     * Imports a batch (Excel read in the browser): {@code rows}, between 1 and 100 with the creation body. All or
     * nothing; it skips those that already exist, so repeating it does not duplicate. With {@code validateOnly} it
     * only checks. It requires {@code CUSTOMERS_CREATE}.
     */
    @PostMapping("/import")
    @ResponseBodyType(ImportResultBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> importRows(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            long id = validator.companyId(companyId);
            var request = ImportCustomersRequest.newBuilder()
                .setCompanyId(id)
                .setValidateOnly(validator.optionalBoolean(json, "validateOnly"))
                .addAllRows(validator.importRows(json, ImportRows.MAX, CREATE_PROPERTIES,
                    (row, rowValidator) -> customerRequest(id, row, rowValidator)))
                .build();
            if (validator.hasProblems()) {
                return Mono.just(validator.badRequest());
            }
            return unary("ImportCustomers", observer -> client.importCustomers(request, authorization, observer),
                HttpStatus.OK, request.getValidateOnly() ? CHECKED_MESSAGE : IMPORTED_MESSAGE,
                (ImportCustomersResponse response) -> new ImportResultBody(response.getNewCount(),
                    response.getExistingRowsList()));
        });
    }

    /**
     * Paginated list; it requires {@code CUSTOMERS_READ}. Filters: {@code q} (name, phone number, email or document),
     * {@code status} (ACTIVE, INACTIVE), {@code sort} ({@code name,asc} by default or {@code createdAt,desc}). Read
     * without effects: safe to retry. The text may be a document: it is not logged.
     */
    @GetMapping
    @ResponseBodyType(value = CustomerListItemBody.class, in = PageBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> list(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "page", required = false) String page,
            @RequestParam(value = "size", required = false) String size,
            @RequestParam(value = "q", required = false) String searchText,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "sort", required = false) String sort) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        String text = searchText == null ? "" : searchText.strip();
        if (text.length() > MAX_QUERY_LENGTH) {
            validator.add("q: maxCharactersExceeded(max=" + MAX_QUERY_LENGTH + ")");
        }
        var request = ListCustomersRequest.newBuilder()
            .setCompanyId(validator.companyId(companyId))
            .setPage(validator.intParam("page", page, 0, RequestValidator.MAX_PAGE, 0))
            .setSize(validator.intParam("size", size, 1, RequestValidator.MAX_SIZE, 0))
            .setQuery(text)
            .setStatus(validator.enumParam("status", status, CustomerRestMapper::parseStatus,
                CustomerStatus.CUSTOMER_STATUS_UNSPECIFIED, CustomerRestMapper.STATUSES))
            .setSort(validator.enumParam("sort", sort, CustomerRestMapper::parseSort,
                CustomerSort.CUSTOMER_SORT_UNSPECIFIED, CustomerRestMapper.SORTS))
            .build();
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        return unary("ListCustomers", observer -> client.listCustomers(request, authorization, observer),
            HttpStatus.OK, LISTED_MESSAGE, CustomerRestMapper::toCustomers);
    }

    /**
     * Record; it requires {@code CUSTOMERS_READ}. A {@code customerId} that is not a UUID is 404, like any customer that
     * does not exist in the company. {@code summary} is not an id: it is reserved for the list's summary (not
     * implemented yet).
     */
    @GetMapping("/{customerId}")
    @ResponseBodyType(CustomerBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> get(@PathVariable("companyId") String companyId,
            @PathVariable("customerId") String customerId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        var request = GetCustomerRequest.newBuilder()
            .setCompanyId(validator.companyId(companyId))
            .setCustomerId(customerId)
            .build();
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        return unary("GetCustomer", observer -> client.getCustomer(request, authorization, observer),
            HttpStatus.OK, READ_MESSAGE, CustomerRestMapper::toCustomer);
    }

    /**
     * Body: the creation one plus {@code version} (required, that of the last record read); it requires
     * {@code CUSTOMERS_UPDATE}.
     * It replaces all the editable fields: an optional one that is not sent becomes empty and an enum gets its default
     * value. 409 if the version is not the current one or if the document belongs to another customer of the company.
     */
    @PutMapping("/{customerId}")
    @ResponseBodyType(CustomerBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> update(@PathVariable("companyId") String companyId,
            @PathVariable("customerId") String customerId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            var request = UpdateCustomerRequest.newBuilder()
                .setCustomerId(customerId)
                .setCustomer(customerRequest(validator.companyId(companyId), json, validator))
                .setVersion(validator.requiredLong(json, "version"))
                .build();
            validator.onlyAllowed(json, UPDATE_PROPERTIES);
            if (validator.hasProblems()) {
                return Mono.just(validator.badRequest());
            }
            return unary("UpdateCustomer", observer -> client.updateCustomer(request, authorization, observer),
                HttpStatus.OK, UPDATED_MESSAGE, CustomerRestMapper::toCustomer);
        });
    }

    /** Fields common to creation and editing; the form problems accumulate in {@code validator}. */
    private static CreateCustomerRequest customerRequest(long companyId, Map<String, Object> json,
        RequestValidator validator) {
        String typeName = validator.requiredText(json, "customerType");
        CustomerType type = typeName == null ? CustomerType.CUSTOMER_TYPE_UNSPECIFIED
            : validator.enumParam("customerType", typeName, CustomerRestMapper::parseCustomerType,
                CustomerType.CUSTOMER_TYPE_UNSPECIFIED, CustomerRestMapper.CUSTOMER_TYPES);
        String fullName = validator.requiredText(json, "fullName");
        return CreateCustomerRequest.newBuilder()
            .setCompanyId(companyId)
            .setCustomerType(type)
            .setFullName(fullName == null ? "" : fullName)
            .setTaxId(validator.optionalText(json, "taxId"))
            .setPrimaryPhone(validator.optionalText(json, "primaryPhone"))
            .setEmail(validator.optionalText(json, "email"))
            .setSecondaryPhone(validator.optionalText(json, "secondaryPhone"))
            .setAddress(validator.optionalText(json, "address"))
            .setProvince(validator.optionalText(json, "province"))
            .setMunicipality(validator.optionalText(json, "municipality"))
            .setCountry(validator.optionalText(json, "country"))
            .setFiscalReceiptType(validator.enumParam("fiscalReceiptType",
                validator.optionalText(json, "fiscalReceiptType"),
                CustomerRestMapper::parseFiscalReceiptType, FiscalReceiptType.FISCAL_RECEIPT_TYPE_UNSPECIFIED,
                CustomerRestMapper.FISCAL_RECEIPT_TYPES))
            .setPaymentTerm(validator.enumParam("paymentTerm", validator.optionalText(json, "paymentTerm"),
                CustomerRestMapper::parsePaymentTerm, PaymentTerm.PAYMENT_TERM_UNSPECIFIED,
                CustomerRestMapper.PAYMENT_TERMS))
            .setCategory(validator.enumParam("category", validator.optionalText(json, "category"),
                CustomerRestMapper::parseCategory, CustomerCategory.CUSTOMER_CATEGORY_UNSPECIFIED,
                CustomerRestMapper.CATEGORIES))
            .setStatus(validator.enumParam("status", validator.optionalText(json, "status"),
                CustomerRestMapper::parseStatus, CustomerStatus.CUSTOMER_STATUS_UNSPECIFIED,
                CustomerRestMapper.STATUSES))
            .setNotes(validator.optionalText(json, "notes"))
            .build();
    }

    @ExceptionHandler(UnsupportedMediaTypeStatusException.class)
    ResponseEntity<ApiResponse<?>> unsupportedMediaType() {
        return GatewayGrpcCalls.errorResponse(HttpStatus.UNSUPPORTED_MEDIA_TYPE.value(), "Unsupported content type",
            "Content-Type: contentType(type=application|subtype=json)");
    }
}
