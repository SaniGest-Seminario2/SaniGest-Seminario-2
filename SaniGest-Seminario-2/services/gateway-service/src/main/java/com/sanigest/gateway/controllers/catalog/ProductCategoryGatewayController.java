package com.sanigest.gateway.controllers.catalog;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.catalog.v1.CategoryKind;
import com.sanigest.contract.catalog.v1.CreateProductCategoryRequest;
import com.sanigest.contract.catalog.v1.ListProductCategoriesRequest;
import com.sanigest.contract.catalog.v1.UpdateProductCategoryRequest;
import com.sanigest.gateway.dtos.catalog.ProductCategoryBody;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.catalog.ProductRestMapper;
import com.sanigest.gateway.openapi.ResponseBodyType;
import com.sanigest.gateway.utils.validator.RequestValidator;
import com.sanigest.grpc.catalog.ProductServiceClient;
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
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.UnsupportedMediaTypeStatusException;

import reactor.core.publisher.Mono;

/**
 * The categories of a company's items. It only checks the form and forwards the Authorization header; permissions and
 * rules are verified by Catalog Service.
 */
@RestController
@RequestMapping("/companies/{companyId}/product-categories")
public class ProductCategoryGatewayController {

    static final String LISTED_MESSAGE = "Categories retrieved";
    static final String CREATED_MESSAGE = "Category created";
    static final String UPDATED_MESSAGE = "Category updated";
    static final Set<String> CREATE_PROPERTIES = Set.of("name", "parentId", "kind");
    static final Set<String> UPDATE_PROPERTIES = Set.of("name", "parentId", "kind", "active", "version");

    private final ProductServiceClient client;

    public ProductCategoryGatewayController(ProductServiceClient client) {
        this.client = client;
    }

    /** All of them, the inactive ones included; it requires {@code PRODUCTS_READ}. Safe to retry. */
    @GetMapping
    @ResponseBodyType(value = ProductCategoryBody.class, in = List.class)
    public Mono<ResponseEntity<ApiResponse<?>>> list(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        var request = ListProductCategoriesRequest.newBuilder().setCompanyId(validator.companyId(companyId)).build();
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        return unary("ListProductCategories", observer -> client.listProductCategories(request, authorization, observer),
            HttpStatus.OK, LISTED_MESSAGE, ProductRestMapper::toCategories);
    }

    /** Active; it requires {@code PRODUCTS_UPDATE}. 400 if its parent already has one with that name. */
    @PostMapping
    @ResponseBodyType(ProductCategoryBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> create(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            validator.onlyAllowed(json, CREATE_PROPERTIES);
            var request = CreateProductCategoryRequest.newBuilder()
                .setCompanyId(validator.companyId(companyId))
                .setName(orEmpty(validator.requiredText(json, "name")))
                .setParentId(validator.optionalText(json, "parentId"))
                .setKind(validator.requiredEnum(json, "kind", ProductRestMapper::parseCategoryKind,
                    CategoryKind.CATEGORY_KIND_UNSPECIFIED, ProductRestMapper.CATEGORY_KINDS))
                .build();
            if (validator.hasProblems()) {
                return Mono.just(validator.badRequest());
            }
            return unary("CreateProductCategory", observer -> client.createProductCategory(request, authorization, observer),
                HttpStatus.CREATED, CREATED_MESSAGE, ProductRestMapper::toCategory);
        });
    }

    /**
     * It replaces all the fields and requires {@code PRODUCTS_UPDATE}. Deactivating it also deactivates its subcategories.
     * {@code name} can only be left empty in the ones of the system. 409 if the version is not the current one.
     */
    @PutMapping("/{categoryId}")
    @ResponseBodyType(ProductCategoryBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> update(@PathVariable("companyId") String companyId,
            @PathVariable("categoryId") String categoryId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            validator.onlyAllowed(json, UPDATE_PROPERTIES);
            var request = UpdateProductCategoryRequest.newBuilder()
                .setCompanyId(validator.companyId(companyId))
                .setCategoryId(categoryId)
                .setName(validator.optionalText(json, "name"))
                .setParentId(validator.optionalText(json, "parentId"))
                .setKind(validator.requiredEnum(json, "kind", ProductRestMapper::parseCategoryKind,
                    CategoryKind.CATEGORY_KIND_UNSPECIFIED, ProductRestMapper.CATEGORY_KINDS))
                .setActive(validator.requiredBoolean(json, "active"))
                .setVersion(validator.requiredLong(json, "version"))
                .build();
            if (validator.hasProblems()) {
                return Mono.just(validator.badRequest());
            }
            return unary("UpdateProductCategory", observer -> client.updateProductCategory(request, authorization, observer),
                HttpStatus.OK, UPDATED_MESSAGE, ProductRestMapper::toCategory);
        });
    }

    private static String orEmpty(String value) {
        return value == null ? "" : value;
    }

    @ExceptionHandler(UnsupportedMediaTypeStatusException.class)
    ResponseEntity<ApiResponse<?>> unsupportedMediaType() {
        return GatewayGrpcCalls.errorResponse(HttpStatus.UNSUPPORTED_MEDIA_TYPE.value(), "Unsupported content type",
            "Content-Type: contentType(type=application|subtype=json)");
    }
}
