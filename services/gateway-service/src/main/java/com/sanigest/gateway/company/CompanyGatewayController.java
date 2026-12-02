package com.sanigest.gateway.company;

import com.sanigest.contract.company.v1.*;
import com.sanigest.http.response.ApiResponse;
import com.sanigest.grpc.company.CompanyServiceClient;
import io.grpc.Context;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/companies")
public class CompanyGatewayController {
    private final CompanyServiceClient client;
    public CompanyGatewayController(CompanyServiceClient client) { this.client = client; }

    public record CreateBody(String name, String legalName, String taxId, String companyType, String economicActivity,
                             String email, String province, String municipality, String currency, String address) {}
    public record CompanyBody(long id, String name, String legalName, String taxId, String companyType, String economicActivity,
                              String email, String province, String municipality, String currency, String address, String ownerId) {}
    private static String value(String value) { return value == null ? "" : value; }

    @PostMapping
    public Mono<ResponseEntity<ApiResponse<?>>> create(@RequestBody CreateBody body,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (authorization == null || authorization.isBlank()) return Mono.just(ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(ApiResponse.error("Authentication required", null)));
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
              var status = switch (error.getStatus().getCode()) {
                  case UNAUTHENTICATED -> HttpStatus.UNAUTHORIZED;
                  case PERMISSION_DENIED -> HttpStatus.FORBIDDEN;
                  case INVALID_ARGUMENT -> HttpStatus.BAD_REQUEST;
                  case ALREADY_EXISTS -> HttpStatus.CONFLICT;
                  case DEADLINE_EXCEEDED -> HttpStatus.GATEWAY_TIMEOUT;
                  case UNAVAILABLE -> HttpStatus.SERVICE_UNAVAILABLE;
                  default -> HttpStatus.INTERNAL_SERVER_ERROR;
              };
              String message = status == HttpStatus.BAD_REQUEST ? "Validation failed" : status == HttpStatus.UNAUTHORIZED ? "Authentication required" : "Request could not be processed";
              Object details = status == HttpStatus.BAD_REQUEST ? error.getStatus().getDescription() : null;
              return Mono.just(ResponseEntity.status(status).body(ApiResponse.error(message, details)));
          });
    }
}
