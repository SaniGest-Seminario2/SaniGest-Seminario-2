package com.sanigest.gateway.controllers.catalog;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.catalog.v1.CreateProductBrandRequest;
import com.sanigest.contract.catalog.v1.ListProductBrandsRequest;
import com.sanigest.contract.catalog.v1.UpdateProductBrandRequest;
import com.sanigest.gateway.dtos.catalog.ProductBrandBody;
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
 * The brands of a company's items. It only checks the form and forwards the Authorization header; permissions and
 * rules are verified by Catalog Service.
 */
@RestController
@RequestMapping("/companies/{companyId}/product-brands")
public class ProductBrandGatewayController {

    static final String LISTED_MESSAGE = "Brands retrieved";
    static final String CREATED_MESSAGE = "Brand created";
    static final String UPDATED_MESSAGE = "Brand updated";
    static final Set<String> CREATE_PROPERTIES = Set.of("name");
    static final Set<String> UPDATE_PROPERTIES = Set.of("name", "active", "version");

    private final ProductServiceClient client;

    public ProductBrandGatewayController(ProductServiceClient client) {
        this.client = client;
    }

    /** All of them, the inactive ones included; it requires {@code PRODUCTS_READ}. Safe to retry. */
    @GetMapping
    @ResponseBodyType(value = ProductBrandBody.class, in = List.class)
    public Mono<ResponseEntity<ApiResponse<?>>> list(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        var request = ListProductBrandsRequest.newBuilder().setCompanyId(validator.companyId(companyId)).build();
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        return unary("ListProductBrands", observer -> client.listProductBrands(request, authorization, observer),
            HttpStatus.OK, LISTED_MESSAGE, ProductRestMapper::toBrands);
    }

    /** Active; it requires {@code PRODUCTS_UPDATE}. 400 if the company already has one with that name. */
    @PostMapping
    @ResponseBodyType(ProductBrandBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> create(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            validator.onlyAllowed(json, CREATE_PROPERTIES);
            var request = CreateProductBrandRequest.newBuilder()
                .setCompanyId(validator.companyId(companyId))
                .setName(orEmpty(validator.requiredText(json, "name")))
                .build();
            if (validator.hasProblems()) {
                return Mono.just(validator.badRequest());
            }
            return unary("CreateProductBrand", observer -> client.createProductBrand(request, authorization, observer),
                HttpStatus.CREATED, CREATED_MESSAGE, ProductRestMapper::toBrand);
        });
    }

    /**
     * It replaces all the fields and requires {@code PRODUCTS_UPDATE}. 409 if the version is not the current one.
     */
    @PutMapping("/{brandId}")
    @ResponseBodyType(ProductBrandBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> update(@PathVariable("companyId") String companyId,
            @PathVariable("brandId") String brandId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            validator.onlyAllowed(json, UPDATE_PROPERTIES);
            var request = UpdateProductBrandRequest.newBuilder()
                .setCompanyId(validator.companyId(companyId))
                .setBrandId(brandId)
                .setName(orEmpty(validator.requiredText(json, "name")))
                .setActive(validator.requiredBoolean(json, "active"))
                .setVersion(validator.requiredLong(json, "version"))
                .build();
            if (validator.hasProblems()) {
                return Mono.just(validator.badRequest());
            }
            return unary("UpdateProductBrand", observer -> client.updateProductBrand(request, authorization, observer),
                HttpStatus.OK, UPDATED_MESSAGE, ProductRestMapper::toBrand);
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
