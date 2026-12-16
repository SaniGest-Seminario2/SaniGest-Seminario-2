package com.sanigest.gateway.controllers;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.company.v1.GetCompanySettingsRequest;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.CompanySettingsRestMapper;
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
 * Configuración de la empresa (docs/company-settings.md). No autentica ni autoriza: reenvía el header
 * {@code Authorization} a Company Service, que exige {@code COMPANY_SETTINGS_READ} / {@code COMPANY_SETTINGS_UPDATE}.
 * Aquí solo se valida la forma del cuerpo.
 * <p>
 * El PUT no se reintenta: tras un 504 el cambio pudo confirmarse y repetirlo con la misma versión recibirá 409.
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
     * Cuerpo: {@code {version, general, fiscal, finance, inventory, documents}} (las 5 secciones completas; reemplaza la
     * configuración). {@code version} es la que se leyó: 0 si nunca se guardó. 409 si otro usuario guardó antes.
     */
    @PutMapping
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
