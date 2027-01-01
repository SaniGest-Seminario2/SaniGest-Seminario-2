package com.sanigest.gateway.controllers.company;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.company.v1.GetCompanySettingsRequest;
import com.sanigest.gateway.dtos.company.CompanySettingsBody;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.company.CompanySettingsRestMapper;
import com.sanigest.gateway.openapi.ResponseBodyType;
import com.sanigest.gateway.utils.validator.RequestValidator;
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

    static final String READ_MESSAGE = "Settings retrieved";
    static final String UPDATED_MESSAGE = "Settings updated";

    private final CompanyServiceClient client;

    public CompanySettingsGatewayController(CompanyServiceClient client) {
        this.client = client;
    }

    @GetMapping
    @ResponseBodyType(CompanySettingsBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> get(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        var validator = new RequestValidator();
        long id = validator.companyId(companyId);
        if (validator.hasProblems()) {
            return Mono.just(validator.badRequest());
        }
        var request = GetCompanySettingsRequest.newBuilder().setCompanyId(id).build();
        return unary("GetCompanySettings", observer -> client.getCompanySettings(request, authorization, observer),
            HttpStatus.OK, READ_MESSAGE, CompanySettingsRestMapper::toSettings);
    }

    /**
     * Body: {@code {version, general, fiscal, finance, inventory, documents}} (all 5 sections complete; it replaces the
     * settings). {@code version} is the one that was read: 0 if they were never saved. 409 if another user saved first.
     */
    @PutMapping
    @ResponseBodyType(CompanySettingsBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> update(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) {
            return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        }
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            long id = validator.companyId(companyId);
            var request = CompanySettingsRestMapper.toRequest(id, json, validator);
            if (validator.hasProblems()) {
                return Mono.just(validator.badRequest());
            }
            return unary("UpdateCompanySettings", observer -> client.updateCompanySettings(request, authorization, observer),
                HttpStatus.OK, UPDATED_MESSAGE, CompanySettingsRestMapper::toSettings);
        });
    }

    @ExceptionHandler(UnsupportedMediaTypeStatusException.class)
    ResponseEntity<ApiResponse<?>> unsupportedMediaType() {
        return GatewayGrpcCalls.errorResponse(HttpStatus.UNSUPPORTED_MEDIA_TYPE.value(), "Unsupported content type",
            "Content-Type: contentType(type=application|subtype=json)");
    }
}
