package com.sanigest.gateway.controllers;

import com.sanigest.contract.company.v1.CompanyResponse;
import com.sanigest.contract.company.v1.CreateCompanyRequest;
import com.sanigest.errors.CommonErrors;
import com.sanigest.errors.ErrorMapper;
import com.sanigest.gateway.dtos.CompanyBody;
import com.sanigest.gateway.openapi.Returns;
import com.sanigest.grpc.company.CompanyServiceClient;
import com.sanigest.http.response.ApiResponse;

import io.grpc.Context;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;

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

    public record CreateBody(String name, String legalName, String taxId, String companyType, String economicActivity,
                             String email, String province, String municipality, String currency, String address) {}
    private static String value(String value) { return value == null ? "" : value; }

    @PostMapping
    @Returns(CompanyBody.class)
    public Mono<ResponseEntity<ApiResponse<?>>> create(@RequestBody CreateBody body,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (authorization == null || authorization.isBlank()) return Mono.just(ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(ApiResponse.error(CommonErrors.AUTHENTICATION_REQUIRED, null)));
        var request = CreateCompanyRequest.newBuilder().setName(value(body.name())).setLegalName(value(body.legalName()))
            .setTaxId(value(body.taxId())).setCompanyType(value(body.companyType())).setEconomicActivity(value(body.economicActivity()))
            .setEmail(value(body.email())).setProvince(value(body.province())).setMunicipality(value(body.municipality()))
            .setCurrency(value(body.currency())).setAddress(value(body.address())).build();
        return Mono.<CompanyResponse>create(sink -> {
            Context.CancellableContext context = Context.current().withCancellation();
            sink.onCancel(() -> context.cancel(null));
            context.run(() -> client.createCompany(request, authorization, new StreamObserver<>() {
                @Override public void onNext(CompanyResponse result) { sink.success(result); }
                @Override public void onError(Throwable error) { sink.error(error); }
                @Override public void onCompleted() { }
            }));
        }).<ResponseEntity<ApiResponse<?>>>map(c -> ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success("Company created",
            new CompanyBody(c.getId(), c.getName(), c.getLegalName(), c.getTaxId(), c.getCompanyType(), c.getEconomicActivity(),
                c.getEmail(), c.getProvince(), c.getMunicipality(), c.getCurrency(), c.getAddress(), c.getOwnerId()))))
          .onErrorResume(StatusRuntimeException.class, error -> {
              var mapped = ErrorMapper.toHttp(error.getStatus());
              return Mono.just(ResponseEntity.status(mapped.status()).body(ApiResponse.error(mapped.message(), mapped.details())));
          });
    }
}
