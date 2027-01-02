package com.sanigest.gateway.controllers.catalog;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.catalog.v1.AssignPriceListRequest;
import com.sanigest.contract.catalog.v1.AssignPriceListResponse;
import com.sanigest.contract.catalog.v1.CreatePriceListRequest;
import com.sanigest.contract.catalog.v1.GetPriceListRequest;
import com.sanigest.contract.catalog.v1.ImportPriceListItemsRequest;
import com.sanigest.contract.catalog.v1.ImportPriceListItemsResponse;
import com.sanigest.contract.catalog.v1.ListPriceListsRequest;
import com.sanigest.contract.catalog.v1.UpdatePriceListRequest;
import com.sanigest.errors.utils.ImportRows;
import com.sanigest.gateway.dtos.catalog.PriceListBody;
import com.sanigest.gateway.dtos.catalog.PriceListSummaryBody;
import com.sanigest.gateway.dtos.common.ImportResultBody;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.catalog.PriceListRestMapper;
import com.sanigest.gateway.openapi.ResponseBodyType;
import com.sanigest.gateway.utils.validator.RequestValidator;
import com.sanigest.grpc.catalog.PriceListServiceClient;
import com.sanigest.http.response.ApiResponse;

import java.util.List;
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
 * The price lists of a company and the customers who have them. It only checks the form and forwards the Authorization header;
 * permissions and rules are verified by Catalog Service.
 */
@RestController
@RequestMapping("/companies/{companyId}")
public class PriceListGatewayController {

    static final Set<String> CREATE_PROPERTIES = Set.of("name", "active", "validFrom", "validTo", "customerCategories", "items");
    static final Set<String> UPDATE_PROPERTIES =
        Set.of("name", "active", "validFrom", "validTo", "customerCategories", "items", "version");
    static final Set<String> IMPORT_PROPERTIES = Set.of("sku", "categoryId", "fixedPrice", "percent", "minQuantity");
    static final Set<String> ASSIGN_PROPERTIES = Set.of("priceListId");

    private final PriceListServiceClient client;

    public PriceListGatewayController(PriceListServiceClient client) {
        this.client = client;
    }

    /**
     * By name, without their prices; it requires {@code PRODUCTS_READ}. With {@code customerId}, only the one assigned to that customer.
     * Safe to retry.
     */
    @GetMapping("/price-lists")
    @ResponseBodyType(value = PriceListSummaryBody.class, in = List.class)
    public Mono<ResponseEntity<ApiResponse<?>>> list(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(value = "customerId", required = false) String customerId) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        var request = ListPriceListsRequest.newBuilder().setCompanyId(validator.companyId(companyId))
            .setCustomerId(customerId == null || customerId.isBlank() ? "" : validator.requireUuid("customerId", customerId.strip()))
            .build();
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        return unary("ListPriceLists", observer -> client.listPriceLists(request, authorization, observer),
            HttpStatus.OK, "Price lists retrieved", PriceListRestMapper::toSummaries);
    }

    /** It requires {@code PRODUCTS_READ}. Safe to retry. */
    @GetMapping("/price-lists/{priceListId}")
    @ResponseBodyType(PriceListBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> get(@PathVariable("companyId") String companyId,
            @PathVariable("priceListId") String priceListId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        var request = GetPriceListRequest.newBuilder().setCompanyId(validator.companyId(companyId)).setPriceListId(priceListId).build();
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        return unary("GetPriceList", observer -> client.getPriceList(request, authorization, observer),
            HttpStatus.OK, "Price list retrieved", PriceListRestMapper::toPriceList);
    }

    /** It requires {@code PRODUCTS_UPDATE}. Each item has {@code productId} or {@code categoryId}, and {@code fixedPrice} or {@code percent}. */
    @PostMapping("/price-lists")
    @ResponseBodyType(PriceListBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> create(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            validator.onlyAllowed(json, CREATE_PROPERTIES);
            var request = CreatePriceListRequest.newBuilder().setCompanyId(validator.companyId(companyId))
                .setValues(PriceListRestMapper.toInput(json, validator)).build();
            if (validator.hasProblems()) {
                return Mono.just(validator.badRequest());
            }
            return unary("CreatePriceList", observer -> client.createPriceList(request, authorization, observer),
                HttpStatus.CREATED, "Price list created", PriceListRestMapper::toPriceList);
        });
    }

    /** It replaces all the fields, the items included, and requires {@code PRODUCTS_UPDATE}. 409 if the version is not the current one. */
    @PutMapping("/price-lists/{priceListId}")
    @ResponseBodyType(PriceListBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> update(@PathVariable("companyId") String companyId,
            @PathVariable("priceListId") String priceListId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            validator.onlyAllowed(json, UPDATE_PROPERTIES);
            var request = UpdatePriceListRequest.newBuilder().setCompanyId(validator.companyId(companyId)).setPriceListId(priceListId)
                .setVersion(validator.requiredLong(json, "version")).setValues(PriceListRestMapper.toInput(json, validator)).build();
            if (validator.hasProblems()) {
                return Mono.just(validator.badRequest());
            }
            return unary("UpdatePriceList", observer -> client.updatePriceList(request, authorization, observer),
                HttpStatus.OK, "Price list updated", PriceListRestMapper::toPriceList);
        });
    }

    /**
     * Adds prices to a list, up to {@value ImportRows#MAX} per request, all or none: one for the same item from the same quantity replaces
     * the one it had. It requires {@code PRODUCTS_UPDATE}. With {@code validateOnly} nothing is recorded.
     */
    @PostMapping("/price-lists/{priceListId}/import")
    @ResponseBodyType(ImportResultBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> importItems(@PathVariable("companyId") String companyId,
            @PathVariable("priceListId") String priceListId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            var request = ImportPriceListItemsRequest.newBuilder().setCompanyId(validator.companyId(companyId)).setPriceListId(priceListId)
                .setValidateOnly(validator.optionalBoolean(json, "validateOnly"))
                .addAllRows(validator.importRows(json, ImportRows.MAX, IMPORT_PROPERTIES, PriceListRestMapper::toImportedPrice)).build();
            if (validator.hasProblems()) {
                return Mono.just(validator.badRequest());
            }
            return unary("ImportPriceListItems", observer -> client.importPriceListItems(request, authorization, observer),
                HttpStatus.OK, request.getValidateOnly() ? "File checked" : "Import completed",
                (ImportPriceListItemsResponse response) -> new ImportResultBody(response.getNewCount(), response.getExistingRowsList()));
        });
    }

    /** The list of a customer, instead of the one they had; {@code priceListId: null}, none. It requires {@code PRODUCTS_UPDATE}. */
    @PutMapping("/customers/{customerId}/price-list")
    @ResponseBodyType(Void.class)
    public Mono<ResponseEntity<ApiResponse<?>>> assign(@PathVariable("companyId") String companyId,
            @PathVariable("customerId") String customerId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            validator.onlyAllowed(json, ASSIGN_PROPERTIES);
            var request = AssignPriceListRequest.newBuilder().setCompanyId(validator.companyId(companyId))
                .setCustomerId(validator.requireUuid("customerId", customerId))
                .setPriceListId(validator.optionalUuid(json, "priceListId")).build();
            if (validator.hasProblems()) {
                return Mono.just(validator.badRequest());
            }
            return unary("AssignPriceList", observer -> client.assignPriceList(request, authorization, observer),
                HttpStatus.OK, "Price list assigned", (AssignPriceListResponse response) -> null);
        });
    }

    @ExceptionHandler(UnsupportedMediaTypeStatusException.class)
    ResponseEntity<ApiResponse<?>> unsupportedMediaType() {
        return GatewayGrpcCalls.errorResponse(HttpStatus.UNSUPPORTED_MEDIA_TYPE.value(), "Unsupported content type",
            "Content-Type: contentType(type=application|subtype=json)");
    }
}
