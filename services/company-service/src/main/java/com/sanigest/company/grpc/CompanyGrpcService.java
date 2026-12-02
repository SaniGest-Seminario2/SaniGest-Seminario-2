package com.sanigest.company.grpc;

import com.sanigest.company.dtos.CompanyRequest;
import com.sanigest.company.dtos.CompanyType;
import com.sanigest.company.dtos.EconomicActivity;
import com.sanigest.company.service.CompanyService;
import com.sanigest.contract.company.v1.*;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import jakarta.validation.Validator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
public class CompanyGrpcService extends CompanyServiceGrpc.CompanyServiceImplBase {
    private static final Logger log = LoggerFactory.getLogger(CompanyGrpcService.class);
    private final CompanyService service;
    private final Validator validator;
    public CompanyGrpcService(CompanyService service, Validator validator) { this.service = service; this.validator = validator; }

    @Override public void createCompany(CreateCompanyRequest request, StreamObserver<CompanyResponse> observer) {
        try {
            var dto = new CompanyRequest(request.getName(), request.getLegalName(), request.getTaxId(),
                CompanyType.valueOf(request.getCompanyType()), EconomicActivity.valueOf(request.getEconomicActivity()),
                request.getEmail(), request.getProvince(), request.getMunicipality(), request.getCurrency(), request.getAddress());
            var violations = validator.validate(dto);
            if (!violations.isEmpty()) {
                String details = violations.stream().map(v -> v.getPropertyPath() + ": " + v.getMessage()).sorted().reduce((a,b) -> a + "; " + b).orElse("Invalid request");
                observer.onError(Status.INVALID_ARGUMENT.withDescription(details).asRuntimeException()); return;
            }
            var company = service.create(dto, GrpcAuthenticationInterceptor.SUBJECT.get());
            observer.onNext(CompanyResponse.newBuilder().setId(company.getId()).setName(company.getName())
                .setLegalName(company.getLegalName()).setTaxId(company.getTaxId()).setCompanyType(company.getCompanyType().name())
                .setEconomicActivity(company.getEconomicActivity().name()).setEmail(company.getEmail()).setProvince(company.getProvince())
                .setMunicipality(company.getMunicipality()).setCurrency(company.getCurrency()).setAddress(company.getAddress())
                .setOwnerId(company.getOwnerId()).build());
            observer.onCompleted();
        } catch (IllegalArgumentException e) {
            observer.onError(Status.INVALID_ARGUMENT.withDescription("Invalid company type or economic activity").asRuntimeException());
        } catch (Exception e) {
            log.error("Error creating company", e);
            observer.onError(com.sanigest.grpc.GrpcErrors.toStatus(e));
        }
    }
}
