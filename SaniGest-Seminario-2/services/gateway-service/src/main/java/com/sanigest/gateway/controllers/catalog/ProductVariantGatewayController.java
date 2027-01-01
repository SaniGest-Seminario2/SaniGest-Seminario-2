package com.sanigest.gateway.controllers.catalog;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.catalog.v1.CreateProductVariantsRequest;
import com.sanigest.contract.catalog.v1.NewProductVariant;
import com.sanigest.contract.catalog.v1.ProductAttribute;
import com.sanigest.contract.catalog.v1.ProductTracking;
import com.sanigest.gateway.dtos.catalog.ProductDetailBody;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.catalog.ProductRestMapper;
import com.sanigest.gateway.openapi.ResponseBodyType;
import com.sanigest.gateway.utils.validator.RequestValidator;
import com.sanigest.grpc.catalog.ProductServiceClient;
import com.sanigest.http.response.ApiResponse;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.UnsupportedMediaTypeStatusException;

import reactor.core.publisher.Mono;

/**
 * The variants of an item. Each one is an item like any other: {@link ProductGatewayController} lists, reads and edits it. It neither
 * authenticates nor authorizes: Catalog Service does. Only the form is validated here.
 */
@RestController
@RequestMapping("/companies/{companyId}/products/{productId}/variants")
public class ProductVariantGatewayController {

    static final String CREATED_MESSAGE = "Variants created";
    static final int MAX_ATTRIBUTES = 3;
    static final int MAX_VARIANTS = 100;
    static final Set<String> PROPERTIES = Set.of("version", "attributes", "variants", "trackInventory", "tracking", "minStock");
    static final Set<String> ATTRIBUTE_PROPERTIES = Set.of("name", "values");
    static final Set<String> VARIANT_PROPERTIES = Set.of("values", "sku", "barcode", "cost", "price", "initialStock");

    private final ProductServiceClient client;

    public ProductVariantGatewayController(ProductServiceClient client) {
        this.client = client;
    }

    /**
     * Creates the chosen combinations, all or none, and returns their parent; it requires {@code PRODUCTS_CREATE} and
     * {@code PRODUCTS_UPDATE}. {@code attributes}: between 1 and 3, always with all their values. {@code variants}: between 1 and 100,
     * with one value per attribute; without {@code sku} it is generated, and without {@code cost} or {@code price} they are the
     * parent's. {@code trackInventory}, {@code tracking} and {@code minStock} are the same for all. 400 in {@code productId} if the item
     * already has stock movements or documents; 409 if {@code version} is not the current one.
     */
    @PostMapping
    @ResponseBodyType(ProductDetailBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> create(@PathVariable("companyId") String companyId,
            @PathVariable("productId") String productId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            validator.onlyAllowed(json, PROPERTIES);
            var request = CreateProductVariantsRequest.newBuilder()
                .setCompanyId(validator.companyId(companyId))
                .setProductId(productId)
                .setVersion(validator.requiredLong(json, "version"))
                .addAllAttributes(attributes(json, validator))
                .addAllVariants(variants(json, validator))
                .setTrackInventory(validator.requiredBoolean(json, "trackInventory"))
                .setTracking(validator.enumParam("tracking", validator.optionalText(json, "tracking"), ProductRestMapper::parseTracking,
                    ProductTracking.PRODUCT_TRACKING_UNSPECIFIED, ProductRestMapper.TRACKINGS))
                .setMinStock(validator.optionalText(json, "minStock"))
                .build();
            if (validator.hasProblems()) return Mono.just(validator.badRequest());
            return unary("CreateProductVariants", observer -> client.createProductVariants(request, authorization, observer),
                HttpStatus.CREATED, CREATED_MESSAGE, ProductRestMapper::toDetail);
        });
    }

    private static List<ProductAttribute> attributes(Map<String, Object> json, RequestValidator validator) {
        var result = new ArrayList<ProductAttribute>();
        var attributes = validator.objectList(json, "attributes", MAX_ATTRIBUTES);
        for (int i = 0; i < attributes.size(); i++) {
            var attribute = attributes.get(i);
            if (attribute == null) continue;
            var fields = validator.atPath("attributes[" + i + "]");
            fields.onlyAllowed(attribute, ATTRIBUTE_PROPERTIES);
            String name = fields.requiredText(attribute, "name");
            result.add(ProductAttribute.newBuilder().setName(name == null ? "" : name)
                .addAllValues(fields.requiredTextList(attribute, "values", MAX_VARIANTS)).build());
        }
        return result;
    }

    private static List<NewProductVariant> variants(Map<String, Object> json, RequestValidator validator) {
        var result = new ArrayList<NewProductVariant>();
        var variants = validator.objectList(json, "variants", MAX_VARIANTS);
        for (int i = 0; i < variants.size(); i++) {
            var variant = variants.get(i);
            if (variant == null) continue;
            var fields = validator.atPath("variants[" + i + "]");
            fields.onlyAllowed(variant, VARIANT_PROPERTIES);
            result.add(NewProductVariant.newBuilder()
                .addAllValues(fields.requiredTextList(variant, "values", MAX_ATTRIBUTES))
                .setSku(fields.optionalText(variant, "sku"))
                .setBarcode(fields.optionalText(variant, "barcode"))
                .setCost(fields.optionalText(variant, "cost"))
                .setPrice(fields.optionalText(variant, "price"))
                .setInitialStock(fields.optionalText(variant, "initialStock"))
                .build());
        }
        return result;
    }

    @ExceptionHandler(UnsupportedMediaTypeStatusException.class)
    ResponseEntity<ApiResponse<?>> unsupportedMediaType() {
        return GatewayGrpcCalls.errorResponse(HttpStatus.UNSUPPORTED_MEDIA_TYPE.value(), "Unsupported content type",
            "Content-Type: contentType(type=application|subtype=json)");
    }
}
