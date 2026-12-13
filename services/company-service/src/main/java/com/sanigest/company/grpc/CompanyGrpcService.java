package com.sanigest.company.grpc;

import com.sanigest.company.dtos.CompanyRequest;
import com.sanigest.company.enums.CompanyType;
import com.sanigest.company.enums.EconomicActivity;
import com.sanigest.company.service.CompanyService;
import com.sanigest.contract.company.v1.*;
import com.sanigest.security.grpc.GrpcSecurityContext;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ErrorMapper;
import com.sanigest.errors.ServiceException;
import com.sanigest.validation.ValidationErrors;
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

    public CompanyGrpcService(CompanyService service, Validator validator) {
        this.service = service;
        this.validator = validator;
    }

    @Override
    public void createCompany(CreateCompanyRequest request, StreamObserver<CompanyResponse> observer) {
        try {
            var errors = new ValidationErrors();
            var companyType = errors.parseEnum(CompanyType.class, request.getCompanyType(), "companyType");
            var economicActivity = errors.parseEnum(EconomicActivity.class, request.getEconomicActivity(),
                    "economicActivity");
            var legalName = request.getLegalName().isBlank() ? request.getName() : request.getLegalName();
            var dto = new CompanyRequest(request.getName(), legalName, request.getTaxId(),
                    companyType, economicActivity,
                    request.getEmail(), request.getProvince(), request.getMunicipality(), request.getCurrency(),
                    request.getAddress());
            if (request.getLegalName().isBlank() && request.getName().isBlank()) {
                errors.validate(validator, dto, "legalName");
            } else {
                errors.validate(validator, dto);
            }
            if (errors.hasErrors()) {
                throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
            }
            var company = service.create(
                    dto,
                    GrpcSecurityContext.getSubject());
            observer.onNext(CompanyResponse.newBuilder().setId(company.getId()).setName(company.getName())
                    .setLegalName(company.getLegalName()).setTaxId(company.getTaxId())
                    .setCompanyType(company.getCompanyType().name())
                    .setEconomicActivity(company.getEconomicActivity().name()).setEmail(company.getEmail())
                    .setProvince(company.getProvince())
                    .setMunicipality(company.getMunicipality()).setCurrency(company.getCurrency())
                    .setAddress(company.getAddress())
                    .setOwnerId(company.getOwnerId()).build());
            observer.onCompleted();
        } catch (ServiceException e) {
            observer.onError(ErrorMapper.toGrpc(e));
        } catch (Exception e) {
            log.error("Error al crear la empresa", e);
            observer.onError(ErrorMapper.toGrpc(e));
        }
    }
}
