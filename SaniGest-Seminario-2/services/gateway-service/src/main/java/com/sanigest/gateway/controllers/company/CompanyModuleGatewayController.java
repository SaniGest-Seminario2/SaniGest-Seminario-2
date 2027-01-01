package com.sanigest.gateway.controllers.company;

import static com.sanigest.gateway.grpc.GatewayGrpcCalls.unary;

import com.sanigest.contract.company.v1.ListCompanyModulesRequest;
import com.sanigest.contract.company.v1.UpdateCompanyModuleRequest;
import com.sanigest.gateway.dtos.company.CompanyModuleBody;
import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.gateway.mappers.company.CompanyModuleRestMapper;
import com.sanigest.gateway.openapi.ResponseBodyType;
import com.sanigest.gateway.utils.validator.RequestValidator;
import com.sanigest.grpc.company.CompanyServiceClient;
import com.sanigest.http.response.ApiResponse;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import reactor.core.publisher.Mono;

/**
 * Modules that the company turns on or off. It neither authenticates nor authorizes: Company Service requires
 * {@code COMPANY_SETTINGS_READ} to see them and {@code COMPANY_SETTINGS_UPDATE} to switch them, and validates the module.
 */
@RestController
@RequestMapping("/companies/{companyId}/modules")
public class CompanyModuleGatewayController {

    private final CompanyServiceClient client;

    public CompanyModuleGatewayController(CompanyServiceClient client) {
        this.client = client;
    }

    @GetMapping
    @ResponseBodyType(value = CompanyModuleBody.class, in = List.class)
    public Mono<ResponseEntity<ApiResponse<?>>> list(@PathVariable("companyId") String companyId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (RequestValidator.isMissing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        var validator = new RequestValidator();
        long id = validator.companyId(companyId);
        if (validator.hasProblems()) return Mono.just(validator.badRequest());
        var request = ListCompanyModulesRequest.newBuilder().setCompanyId(id).build();
        return unary("ListCompanyModules", observer -> client.listCompanyModules(request, authorization, observer),
            HttpStatus.OK, "Modules retrieved", CompanyModuleRestMapper::toModules);
    }

    /** Body: {@code {enabled}}. It returns every module, because switching one can switch others. */
    @PutMapping("/{module}")
    @ResponseBodyType(value = CompanyModuleBody.class, in = List.class)
    public Mono<ResponseEntity<ApiResponse<?>>> update(@PathVariable("companyId") String companyId,
            @PathVariable("module") String module,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody Mono<Map<String, Object>> body) {
        if (RequestValidator.isMissing(authorization)) return Mono.just(GatewayGrpcCalls.unauthenticatedResponse());
        return RequestValidator.withJsonBody(body, json -> {
            var validator = new RequestValidator();
            validator.onlyAllowed(json, Set.of("enabled"));
            long id = validator.companyId(companyId);
            boolean enabled = validator.requiredBoolean(json, "enabled");
            if (validator.hasProblems()) return Mono.just(validator.badRequest());
            var request = UpdateCompanyModuleRequest.newBuilder().setCompanyId(id).setModule(module).setEnabled(enabled).build();
            return unary("UpdateCompanyModule", observer -> client.updateCompanyModule(request, authorization, observer),
                HttpStatus.OK, "Module updated", CompanyModuleRestMapper::toModules);
        });
    }
}
