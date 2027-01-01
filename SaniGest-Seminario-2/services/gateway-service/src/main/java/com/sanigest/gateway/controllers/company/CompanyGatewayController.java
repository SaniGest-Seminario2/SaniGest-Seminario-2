package com.sanigest.gateway.controllers.company;

import com.sanigest.contract.company.v1.CompanyResponse;
import com.sanigest.contract.company.v1.CreateCompanyRequest;
import com.sanigest.errors.exceptions.CommonErrors;
import com.sanigest.errors.mappers.ErrorMapper;
import com.sanigest.gateway.dtos.company.CompanyBody;
import com.sanigest.gateway.mappers.company.CompanyRestMapper;
import com.sanigest.gateway.openapi.ResponseBodyType;
import com.sanigest.grpc.company.CompanyServiceClient;
import com.sanigest.http.response.ApiResponse;

import io.grpc.Context;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;

import java.util.Map;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/companies")
public class CompanyGatewayController {
    private final CompanyServiceClient client;
    public CompanyGatewayController(CompanyServiceClient client) { this.client = client; }

    /** @param modules the ones turned on or off when registering; the rest have their default */
    public record CreateBody(String name, String legalName, String taxId, String companyType, String economicActivity,
                             String email, String country, String province, String municipality, String currency, String address,
                             @Nullable Map<String, Boolean> modules) {}
    /** Without the ones that arrive without a value: they keep their default. */
    private static Map<String, Boolean> chosenModules(CreateBody body) {
        if (body.modules() == null) return Map.of();
        return body.modules().entrySet().stream().filter(choice -> choice.getValue() != null)
            .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    private static String textValue(String value) { return value == null ? "" : value; }

    @PostMapping
    @ResponseBodyType(CompanyBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> create(@RequestBody CreateBody body,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (authorization == null || authorization.isBlank()) return Mono.just(ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(ApiResponse.error(CommonErrors.AUTHENTICATION_REQUIRED, null)));
        var request = CreateCompanyRequest.newBuilder().setName(textValue(body.name()))
            .setLegalName(textValue(body.legalName()))
            .setTaxId(textValue(body.taxId())).setCompanyType(textValue(body.companyType()))
            .setEconomicActivity(textValue(body.economicActivity()))
            .setEmail(textValue(body.email())).setCountry(textValue(body.country()))
            .setProvince(textValue(body.province())).setMunicipality(textValue(body.municipality()))
            .setCurrency(textValue(body.currency())).setAddress(textValue(body.address()))
            .putAllModules(chosenModules(body)).build();
        return Mono.<CompanyResponse>create(sink -> {
            Context.CancellableContext context = Context.current().withCancellation();
            sink.onCancel(() -> context.cancel(null));
            context.run(() -> client.createCompany(request, authorization, new StreamObserver<>() {
                @Override public void onNext(CompanyResponse result) { sink.success(result); }
                @Override public void onError(Throwable error) { sink.error(error); }
                @Override public void onCompleted() { }
            }));
        }).<ResponseEntity<ApiResponse<?>>>map(response -> ResponseEntity.status(HttpStatus.CREATED)
            .body(ApiResponse.success("Company created",
            CompanyRestMapper.toCompany(response))))
          .onErrorResume(StatusRuntimeException.class, error -> {
              var mapped = ErrorMapper.toHttp(error.getStatus());
              return Mono.just(ResponseEntity.status(mapped.status()).body(ApiResponse.error(mapped.message(), mapped.details())));
          });
    }
}
