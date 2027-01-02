package com.sanigest.gateway.controllers.supplier;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.purchasing.v1.CreateSupplierRequest;
import com.sanigest.contract.purchasing.v1.GetSupplierRequest;
import com.sanigest.contract.purchasing.v1.ImportSuppliersRequest;
import com.sanigest.contract.purchasing.v1.ImportSuppliersResponse;
import com.sanigest.contract.purchasing.v1.ListSuppliersRequest;
import com.sanigest.contract.purchasing.v1.SupplierCategory;
import com.sanigest.contract.purchasing.v1.SupplierPaymentTerm;
import com.sanigest.contract.purchasing.v1.SupplierSort;
import com.sanigest.contract.purchasing.v1.SupplierStatus;
import com.sanigest.contract.purchasing.v1.SupplyType;
import com.sanigest.contract.purchasing.v1.UpdateSupplierRequest;
import com.sanigest.errors.utils.ImportRows;
import com.sanigest.gateway.dtos.common.ImportResultBody;
import com.sanigest.gateway.dtos.common.PageBody;
import com.sanigest.gateway.dtos.supplier.SupplierBody;
import com.sanigest.gateway.dtos.supplier.SupplierDetailBody;
import com.sanigest.gateway.dtos.supplier.SupplierListItemBody;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.supplier.SupplierRestMapper;
import com.sanigest.gateway.openapi.ResponseBodyType;
import com.sanigest.gateway.utils.validator.RequestValidator;
import com.sanigest.grpc.purchasing.SupplierServiceClient;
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
 * A company's suppliers. It neither authenticates nor authorizes: it forwards the {@code Authorization} header to
 * Purchasing Service, which validates the JWT and requires each operation's permission in the company (Company
 * Service). Only the form is validated here: types, required fields, enum values and allowed properties. The service
 * validates lengths, phone and email format, the document's check digit and the credit days rule.
 * <p>
 * It is not retried: after a 504 the supplier may have been recorded and a new attempt with the same document will get
 * 409; so will repeating an edit with the same version.
 */
@RestController
@RequestMapping("/companies/{companyId}/suppliers")
public class SupplierGatewayController {

    static final String CREATED_MESSAGE = "Supplier created";
    static final String LISTED_MESSAGE = "Suppliers retrieved";
    static final String READ_MESSAGE = "Supplier retrieved";
    static final String UPDATED_MESSAGE = "Supplier updated";
    static final String CHECKED_MESSAGE = "File checked";
    static final String IMPORTED_MESSAGE = "Import completed";
    static final int MAX_QUERY_LENGTH = 100;
    static final Set<String> CREATE_PROPERTIES = Set.of("name", "taxId", "contactName", "phone", "email", "address",
        "supplyType", "category", "paymentTerm", "creditTermDays", "status", "notes");
    static final Set<String> UPDATE_PROPERTIES = Stream.concat(CREATE_PROPERTIES.stream(), Stream.of("version"))
        .collect(Collectors.toUnmodifiableSet());

    private final SupplierServiceClient client;

    public SupplierGatewayController(SupplierServiceClient client) {
        this.client = client;
    }

    /**
     * Paginated list; it requires {@code SUPPLIERS_READ} (Purchasing Service verifies it). {@code q} searches name,
     * contact, phone number, document (without hyphens) and category; {@code status} filters by status; {@code sort}
     * accepts {@code name,asc} (default) or {@code createdAt,desc}. Read without effects: safe to retry.
     */
    @GetMapping
    @ResponseBodyType(value = SupplierListItemBody.class, in = PageBody.class)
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
        var request = ListSuppliersRequest.newBuilder()
            .setCompanyId(validator.companyId(companyId))
            .setPage(validator.intParam("page", page, 0, RequestValidator.MAX_PAGE, 0))
            .setSize(validator.intParam("size", size, 1, RequestValidator.MAX_SIZE, 0))
            .setQuery(text)
            .setStatus(validator.enumParam("status", status, SupplierRestMapper::parseStatus,
                SupplierStatus.SUPPLIER_STATUS_UNSPECIFIED, SupplierRestMapper.STATUSES))
            .setSort(validator.enumParam("sort", sort, SupplierRestMapper::parseSort,
                SupplierSort.SUPPLIER_SORT_UNSPECIFIED, SupplierRestMapper.SORTS))
            .build();
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        return unary("ListSuppliers", observer -> client.listSuppliers(request, authorization, observer),
            HttpStatus.OK, LISTED_MESSAGE, SupplierRestMapper::toSuppliers);
    }

    /**
     * Body: {@code name} required. Defaults: {@code supplyType=BOTH}, {@code paymentTerm=CASH}, {@code status=ACTIVE},
     * no category. {@code creditTermDays} (15, 30, 60 or 90) is required with {@code CREDIT} or {@code BOTH} and is
     * not accepted with {@code CASH}.
     */
    @PostMapping
    @ResponseBodyType(SupplierBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> create(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            long id = validator.companyId(companyId);
            var request = supplierRequest(id, json, validator);
            validator.onlyAllowed(json, CREATE_PROPERTIES);
            if (validator.hasProblems()) {
                return Mono.just(validator.badRequest());
            }
            return unary("CreateSupplier", observer -> client.createSupplier(request, authorization, observer),
                HttpStatus.CREATED, CREATED_MESSAGE, SupplierRestMapper::toSupplier);
        });
    }

    /**
     * Imports a batch (Excel read in the browser): {@code rows}, between 1 and 100 with the creation body. All or
     * nothing; it skips those that already exist, so repeating it does not duplicate. With {@code validateOnly} it
     * only checks. It requires {@code SUPPLIERS_CREATE}.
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
            var request = ImportSuppliersRequest.newBuilder()
                .setCompanyId(id)
                .setValidateOnly(validator.optionalBoolean(json, "validateOnly"))
                .addAllRows(validator.importRows(json, ImportRows.MAX, CREATE_PROPERTIES,
                    (row, rowValidator) -> supplierRequest(id, row, rowValidator)))
                .build();
            if (validator.hasProblems()) {
                return Mono.just(validator.badRequest());
            }
            return unary("ImportSuppliers", observer -> client.importSuppliers(request, authorization, observer),
                HttpStatus.OK, request.getValidateOnly() ? CHECKED_MESSAGE : IMPORTED_MESSAGE,
                (ImportSuppliersResponse response) -> new ImportResultBody(response.getNewCount(),
                    response.getExistingRowsList()));
        });
    }

    /**
     * Record; it requires {@code SUPPLIERS_READ}. A {@code supplierId} that is not a UUID is 404, like any supplier
     * that does not exist in the company (the service decides it, after validating the user). Safe to retry.
     */
    @GetMapping("/{supplierId}")
    @ResponseBodyType(SupplierDetailBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> get(@PathVariable("companyId") String companyId,
            @PathVariable("supplierId") String supplierId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        var request = GetSupplierRequest.newBuilder()
            .setCompanyId(validator.companyId(companyId))
            .setSupplierId(supplierId)
            .build();
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        return unary("GetSupplier", observer -> client.getSupplier(request, authorization, observer),
            HttpStatus.OK, READ_MESSAGE, SupplierRestMapper::toDetail);
    }

    /**
     * Body: the creation one plus {@code version} (required, that of the last record read); it requires
     * {@code SUPPLIERS_UPDATE}.
     * It replaces all the editable fields: an optional one that is not sent becomes empty and an enum gets its default
     * value. 409 if the version is not the current one or if the document belongs to another supplier of the company.
     */
    @PutMapping("/{supplierId}")
    @ResponseBodyType(SupplierDetailBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> update(@PathVariable("companyId") String companyId,
            @PathVariable("supplierId") String supplierId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            var request = UpdateSupplierRequest.newBuilder()
                .setSupplierId(supplierId)
                .setSupplier(supplierRequest(validator.companyId(companyId), json, validator))
                .setVersion(validator.requiredLong(json, "version"))
                .build();
            validator.onlyAllowed(json, UPDATE_PROPERTIES);
            if (validator.hasProblems()) {
                return Mono.just(validator.badRequest());
            }
            return unary("UpdateSupplier", observer -> client.updateSupplier(request, authorization, observer),
                HttpStatus.OK, UPDATED_MESSAGE, SupplierRestMapper::toDetail);
        });
    }

    /** Fields common to creation and editing; the form problems accumulate in {@code shape}. */
    private static CreateSupplierRequest supplierRequest(long companyId, Map<String, Object> json,
        RequestValidator validator) {
        String name = validator.requiredText(json, "name");
        return CreateSupplierRequest.newBuilder()
            .setCompanyId(companyId)
            .setName(name == null ? "" : name)
            .setTaxId(validator.optionalText(json, "taxId"))
            .setContactName(validator.optionalText(json, "contactName"))
            .setPhone(validator.optionalText(json, "phone"))
            .setEmail(validator.optionalText(json, "email"))
            .setAddress(validator.optionalText(json, "address"))
            .setSupplyType(validator.enumParam("supplyType", validator.optionalText(json, "supplyType"),
                SupplierRestMapper::parseSupplyType, SupplyType.SUPPLY_TYPE_UNSPECIFIED,
                SupplierRestMapper.SUPPLY_TYPES))
            .setCategory(validator.enumParam("category", validator.optionalText(json, "category"),
                SupplierRestMapper::parseCategory, SupplierCategory.SUPPLIER_CATEGORY_UNSPECIFIED,
                SupplierRestMapper.CATEGORIES))
            .setPaymentTerm(validator.enumParam("paymentTerm", validator.optionalText(json, "paymentTerm"),
                SupplierRestMapper::parsePaymentTerm, SupplierPaymentTerm.SUPPLIER_PAYMENT_TERM_UNSPECIFIED,
                SupplierRestMapper.PAYMENT_TERMS))
            .setCreditTermDays(validator.optionalInt(json, "creditTermDays"))
            .setStatus(validator.enumParam("status", validator.optionalText(json, "status"),
                SupplierRestMapper::parseStatus, SupplierStatus.SUPPLIER_STATUS_UNSPECIFIED,
                SupplierRestMapper.STATUSES))
            .setNotes(validator.optionalText(json, "notes"))
            .build();
    }

    @ExceptionHandler(UnsupportedMediaTypeStatusException.class)
    ResponseEntity<ApiResponse<?>> unsupportedMediaType() {
        return GatewayGrpcCalls.errorResponse(HttpStatus.UNSUPPORTED_MEDIA_TYPE.value(), "Unsupported content type",
            "Content-Type: contentType(type=application|subtype=json)");
    }
}
