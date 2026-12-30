package com.sanigest.gateway.controllers;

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
import com.sanigest.errors.ImportRows;
import com.sanigest.gateway.dtos.CustomerBody;
import com.sanigest.gateway.dtos.CustomerListItemBody;
import com.sanigest.gateway.dtos.ImportResultBody;
import com.sanigest.gateway.dtos.PageBody;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.CustomerRestMapper;
import com.sanigest.gateway.openapi.Returns;
import com.sanigest.gateway.utils.RequestShape;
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

    static final String CREATED_MESSAGE = "Cliente registrado correctamente";
    static final String UPDATED_MESSAGE = "Cliente actualizado correctamente";
    static final String LISTED_MESSAGE = "Clientes obtenidos";
    static final String READ_MESSAGE = "Cliente obtenido";
    static final String CHECKED_MESSAGE = "Archivo comprobado";
    static final String IMPORTED_MESSAGE = "Importación completada";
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
     * {@code paymentTerm=CASH}, {@code category=REGULAR}, {@code status=ACTIVE}, {@code country="República Dominicana"}.
     */
    @PostMapping
    @Returns(CustomerBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> create(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        return RequestShape.withJsonBody(body, json -> {
            var shape = new RequestShape();
            var request = customerRequest(shape.companyId(companyId), json, shape);
            shape.onlyAllowed(json, CREATE_PROPERTIES);
            if (shape.hasProblems()) {
                return Mono.just(shape.badRequest());
            }
            return unary("CreateCustomer", observer -> client.createCustomer(request, authorization, observer),
                HttpStatus.CREATED, CREATED_MESSAGE, CustomerRestMapper::customer);
        });
    }

    /**
     * Imports a batch (Excel read in the browser): {@code rows}, between 1 and 100 with the creation body. All or
     * nothing; it skips those that already exist, so repeating it does not duplicate. With {@code validateOnly} it
     * only checks. It requires {@code CUSTOMERS_CREATE}.
     */
    @PostMapping("/import")
    @Returns(ImportResultBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> importRows(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        return RequestShape.withJsonBody(body, json -> {
            var shape = new RequestShape();
            long id = shape.companyId(companyId);
            var request = ImportCustomersRequest.newBuilder()
                .setCompanyId(id)
                .setValidateOnly(shape.optionalBoolean(json, "validateOnly"))
                .addAllRows(shape.importRows(json, ImportRows.MAX, CREATE_PROPERTIES,
                    (row, rowShape) -> customerRequest(id, row, rowShape)))
                .build();
            if (shape.hasProblems()) {
                return Mono.just(shape.badRequest());
            }
            return unary("ImportCustomers", observer -> client.importCustomers(request, authorization, observer),
                HttpStatus.OK, request.getValidateOnly() ? CHECKED_MESSAGE : IMPORTED_MESSAGE,
                (ImportCustomersResponse r) -> new ImportResultBody(r.getNewCount(), r.getExistingRowsList()));
        });
    }

    /**
     * Paginated list; it requires {@code CUSTOMERS_READ}. Filters: {@code q} (name, phone number, email or document),
     * {@code status} (ACTIVE, INACTIVE), {@code sort} ({@code name,asc} by default or {@code createdAt,desc}). Read
     * without effects: safe to retry. The text may be a document: it is not logged.
     */
    @GetMapping
    @Returns(value = CustomerListItemBody.class, in = PageBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> list(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "page", required = false) String page,
            @RequestParam(value = "size", required = false) String size,
            @RequestParam(value = "q", required = false) String q,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "sort", required = false) String sort) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        var shape = new RequestShape();
        String text = q == null ? "" : q.strip();
        if (text.length() > MAX_QUERY_LENGTH) {
            shape.add("q: No debe superar " + MAX_QUERY_LENGTH + " caracteres");
        }
        var request = ListCustomersRequest.newBuilder()
            .setCompanyId(shape.companyId(companyId))
            .setPage(shape.intParam("page", page, 0, RequestShape.MAX_PAGE, 0))
            .setSize(shape.intParam("size", size, 1, RequestShape.MAX_SIZE, 0))
            .setQuery(text)
            .setStatus(shape.enumParam("status", status, CustomerRestMapper::parseStatus,
                CustomerStatus.CUSTOMER_STATUS_UNSPECIFIED, CustomerRestMapper.STATUSES))
            .setSort(shape.enumParam("sort", sort, CustomerRestMapper::parseSort,
                CustomerSort.CUSTOMER_SORT_UNSPECIFIED, CustomerRestMapper.SORTS))
            .build();
        if (shape.hasProblems()) {
            return Mono.just(shape.badRequest());
        }
        return unary("ListCustomers", observer -> client.listCustomers(request, authorization, observer),
            HttpStatus.OK, LISTED_MESSAGE, CustomerRestMapper::customers);
    }

    /**
     * Record; it requires {@code CUSTOMERS_READ}. A {@code customerId} that is not a UUID is 404, like any customer that
     * does not exist in the company. {@code summary} is not an id: it is reserved for the list's summary (not
     * implemented yet).
     */
    @GetMapping("/{customerId}")
    @Returns(CustomerBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> get(@PathVariable("companyId") String companyId,
            @PathVariable("customerId") String customerId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        var shape = new RequestShape();
        var request = GetCustomerRequest.newBuilder()
            .setCompanyId(shape.companyId(companyId))
            .setCustomerId(customerId)
            .build();
        if (shape.hasProblems()) {
            return Mono.just(shape.badRequest());
        }
        return unary("GetCustomer", observer -> client.getCustomer(request, authorization, observer),
            HttpStatus.OK, READ_MESSAGE, CustomerRestMapper::customer);
    }

    /**
     * Body: the creation one plus {@code version} (required, that of the last record read); it requires
     * {@code CUSTOMERS_UPDATE}.
     * It replaces all the editable fields: an optional one that is not sent becomes empty and an enum gets its default
     * value. 409 if the version is not the current one or if the document belongs to another customer of the company.
     */
    @PutMapping("/{customerId}")
    @Returns(CustomerBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> update(@PathVariable("companyId") String companyId,
            @PathVariable("customerId") String customerId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        return RequestShape.withJsonBody(body, json -> {
            var shape = new RequestShape();
            var request = UpdateCustomerRequest.newBuilder()
                .setCustomerId(customerId)
                .setCustomer(customerRequest(shape.companyId(companyId), json, shape))
                .setVersion(shape.requiredLong(json, "version"))
                .build();
            shape.onlyAllowed(json, UPDATE_PROPERTIES);
            if (shape.hasProblems()) {
                return Mono.just(shape.badRequest());
            }
            return unary("UpdateCustomer", observer -> client.updateCustomer(request, authorization, observer),
                HttpStatus.OK, UPDATED_MESSAGE, CustomerRestMapper::customer);
        });
    }

    /** Fields common to creation and editing; the form problems accumulate in {@code shape}. */
    private static CreateCustomerRequest customerRequest(long companyId, Map<String, Object> json, RequestShape shape) {
        String typeName = shape.requiredText(json, "customerType");
        CustomerType type = typeName == null ? CustomerType.CUSTOMER_TYPE_UNSPECIFIED
            : shape.enumParam("customerType", typeName, CustomerRestMapper::parseCustomerType,
                CustomerType.CUSTOMER_TYPE_UNSPECIFIED, CustomerRestMapper.CUSTOMER_TYPES);
        String fullName = shape.requiredText(json, "fullName");
        return CreateCustomerRequest.newBuilder()
            .setCompanyId(companyId)
            .setCustomerType(type)
            .setFullName(fullName == null ? "" : fullName)
            .setTaxId(shape.optionalText(json, "taxId"))
            .setPrimaryPhone(shape.optionalText(json, "primaryPhone"))
            .setEmail(shape.optionalText(json, "email"))
            .setSecondaryPhone(shape.optionalText(json, "secondaryPhone"))
            .setAddress(shape.optionalText(json, "address"))
            .setProvince(shape.optionalText(json, "province"))
            .setMunicipality(shape.optionalText(json, "municipality"))
            .setCountry(shape.optionalText(json, "country"))
            .setFiscalReceiptType(shape.enumParam("fiscalReceiptType", shape.optionalText(json, "fiscalReceiptType"),
                CustomerRestMapper::parseFiscalReceiptType, FiscalReceiptType.FISCAL_RECEIPT_TYPE_UNSPECIFIED,
                CustomerRestMapper.FISCAL_RECEIPT_TYPES))
            .setPaymentTerm(shape.enumParam("paymentTerm", shape.optionalText(json, "paymentTerm"),
                CustomerRestMapper::parsePaymentTerm, PaymentTerm.PAYMENT_TERM_UNSPECIFIED,
                CustomerRestMapper.PAYMENT_TERMS))
            .setCategory(shape.enumParam("category", shape.optionalText(json, "category"),
                CustomerRestMapper::parseCategory, CustomerCategory.CUSTOMER_CATEGORY_UNSPECIFIED,
                CustomerRestMapper.CATEGORIES))
            .setStatus(shape.enumParam("status", shape.optionalText(json, "status"),
                CustomerRestMapper::parseStatus, CustomerStatus.CUSTOMER_STATUS_UNSPECIFIED,
                CustomerRestMapper.STATUSES))
            .setNotes(shape.optionalText(json, "notes"))
            .build();
    }

    @ExceptionHandler(UnsupportedMediaTypeStatusException.class)
    ResponseEntity<ApiResponse<?>> unsupportedMediaType() {
        return GatewayGrpcCalls.error(HttpStatus.UNSUPPORTED_MEDIA_TYPE.value(), "Tipo de contenido no soportado",
            "Content-Type: Debe ser application/json");
    }
}
