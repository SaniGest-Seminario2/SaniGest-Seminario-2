package com.sanigest.gateway.controllers;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.company.v1.GetCompanySettingsRequest;
import com.sanigest.gateway.dtos.CompanySettingsBody;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.CompanySettingsRestMapper;
import com.sanigest.gateway.openapi.Returns;
import com.sanigest.gateway.utils.RequestShape;
import com.sanigest.grpc.company.CompanyServiceClient;
import com.sanigest.http.response.ApiResponse;

import java.util.Map;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.UnsupportedMediaTypeStatusException;

import reactor.core.publisher.Mono;

/**
 * Company settings (docs/company-settings.md). It neither authenticates nor authorizes: it forwards the
 * {@code Authorization} header to Company Service, which requires {@code COMPANY_READ} /
 * {@code COMPANY_SETTINGS_UPDATE}.
 * Only the body's form is validated here.
 * <p>
 * The PUT is not retried: after a 504 the change may have been committed and repeating it with the same version
 * will get 409.
 */
@RestController
@RequestMapping("/companies/{companyId}/settings")
public class CompanySettingsGatewayController {

    static final String READ_MESSAGE = "Configuración obtenida";
    static final String UPDATED_MESSAGE = "Configuración actualizada";

    private final CompanyServiceClient client;

    public CompanySettingsGatewayController(CompanyServiceClient client) {
        this.client = client;
    }

    @GetMapping
    @Returns(CompanySettingsBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> get(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        var shape = new RequestShape();
        long id = shape.companyId(companyId);
        if (shape.hasProblems()) {
            return Mono.just(shape.badRequest());
        }
        var request = GetCompanySettingsRequest.newBuilder().setCompanyId(id).build();
        return unary("GetCompanySettings", observer -> client.getCompanySettings(request, authorization, observer),
            HttpStatus.OK, READ_MESSAGE, CompanySettingsRestMapper::settings);
    }

    /**
     * Body: {@code {version, general, fiscal, finance, inventory, documents}} (all 5 sections complete; it replaces the
     * settings). {@code version} is the one that was read: 0 if they were never saved. 409 if another user saved first.
     */
    @PutMapping
    @Returns(CompanySettingsBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> update(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestShape.missing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticated());
        }
        return RequestShape.withJsonBody(body, json -> {
            var shape = new RequestShape();
            long id = shape.companyId(companyId);
            var request = CompanySettingsRestMapper.toRequest(id, json, shape);
            if (shape.hasProblems()) {
                return Mono.just(shape.badRequest());
            }
            return unary("UpdateCompanySettings", observer -> client.updateCompanySettings(request, authorization, observer),
                HttpStatus.OK, UPDATED_MESSAGE, CompanySettingsRestMapper::settings);
        });
    }

    @ExceptionHandler(UnsupportedMediaTypeStatusException.class)
    ResponseEntity<ApiResponse<?>> unsupportedMediaType() {
        return GatewayGrpcCalls.error(HttpStatus.UNSUPPORTED_MEDIA_TYPE.value(), "Tipo de contenido no soportado",
            "Content-Type: Debe ser application/json");
    }
}
