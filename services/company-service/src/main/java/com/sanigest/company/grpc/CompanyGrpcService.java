package com.sanigest.company.grpc;

import com.sanigest.company.dtos.CompanyRequest;
import com.sanigest.company.enums.CompanyType;
import com.sanigest.company.enums.EconomicActivity;
import com.sanigest.company.service.CompanyInvitationFacade;
import com.sanigest.company.service.CompanyService;
import com.sanigest.company.client.CurrentUserResolver;
import com.sanigest.contract.company.v1.*;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ErrorMapper;
import com.sanigest.errors.ServiceException;
import com.sanigest.validation.ValidationErrors;
import io.grpc.stub.StreamObserver;
import jakarta.validation.Validator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import com.sanigest.company.mappers.CompanyInvitationGrpcMapper;

@Component
public class CompanyGrpcService extends CompanyServiceGrpc.CompanyServiceImplBase {
    private static final Logger log = LoggerFactory.getLogger(CompanyGrpcService.class);
    private final CompanyService service;
    private final Validator validator;
    private final CurrentUserResolver currentUser;
    private final CompanyInvitationFacade invitations;
    private final CompanyInvitationGrpcMapper invitationMapper;

    public CompanyGrpcService(CompanyService service, Validator validator, CurrentUserResolver currentUser,
            CompanyInvitationFacade invitations, CompanyInvitationGrpcMapper invitationMapper) {
        this.service = service;
        this.validator = validator;
        this.currentUser = currentUser;
        this.invitations = invitations;
        this.invitationMapper = invitationMapper;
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
            // Llamada remota a User Service fuera de la transacción de CompanyService.create.
            var owner = currentUser.resolve();
            var company = service.create(dto, owner.userId());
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

    /**
     * Expone el caso de uso existente. La forma de la solicitud se valida antes de consultar User Service;
     * {@link CompanyInvitationFacade} resuelve al actor (fuera de la transacción) y {@code CompanyInvitationService}
     * aplica autorización, delegación y Transactional Outbox. La respuesta se emite después del commit: no espera
     * a Kafka ni al envío del correo. Ningún dato secreto sale de aquí.
     */
    @Override
    public void createInvitation(CreateInvitationRequest request, StreamObserver<CompanyInvitationResponse> observer) {
        long started = System.nanoTime();
        CompanyInvitationResponse response;
        try {
            var command = invitationMapper.toCommand(request);
            var created = invitations.createInvitation(command);
            response = invitationMapper.toResponse(created);
        } catch (ServiceException e) {
            log.info("CreateInvitation rechazada: companyId={}, code={}, durationMs={}", request.getCompanyId(),
                e.getCode(), elapsedMillis(started));
            observer.onError(ErrorMapper.toGrpc(e));
            return;
        } catch (Exception e) {
            log.error("Error inesperado en CreateInvitation: companyId={}", request.getCompanyId(), e);
            observer.onError(ErrorMapper.toGrpc(e));
            return;
        }
        log.info("CreateInvitation completada: companyId={}, invitationId={}, durationMs={}", response.getCompanyId(),
            response.getId(), elapsedMillis(started));
        observer.onNext(response);
        observer.onCompleted();
    }

    /**
     * Expone la aceptación. El mapper valida la forma (sin consultar nada); {@link CompanyInvitationFacade} resuelve
     * al destinatario con el JWT validado por {@code GrpcAuthenticationInterceptor} (fuera de la transacción) y
     * {@code AcceptInvitationService} aplica todas las reglas. La respuesta se emite después del commit.
     * <p>
     * La solicitud contiene el token: nunca se registra ni la solicitud ni su {@code toString()}, y el
     * {@code invitationId} recibido tampoco (es texto arbitrario del cliente hasta validarse).
     */
    @Override
    public void acceptInvitation(AcceptInvitationRequest request, StreamObserver<AcceptInvitationResponse> observer) {
        long started = System.nanoTime();
        AcceptInvitationResponse response;
        try {
            var command = invitationMapper.toCommand(request);
            var accepted = invitations.acceptInvitation(command);
            response = invitationMapper.toResponse(accepted);
        } catch (ServiceException e) {
            log.info("AcceptInvitation rechazada: code={}, durationMs={}", e.getCode(), elapsedMillis(started));
            observer.onError(ErrorMapper.toGrpc(e));
            return;
        } catch (Exception e) {
            // Solo el tipo: el mensaje o la causa de una excepción de persistencia no deben llegar al cliente.
            log.error("Error inesperado en AcceptInvitation: type={}", e.getClass().getName(), e);
            observer.onError(ErrorMapper.toGrpc(e));
            return;
        }
        log.info("AcceptInvitation completada: invitationId={}, companyId={}, membershipId={}, durationMs={}",
            response.getInvitationId(), response.getCompanyId(), response.getMembershipId(), elapsedMillis(started));
        observer.onNext(response);
        observer.onCompleted();
    }

    private static long elapsedMillis(long started) {
        return (System.nanoTime() - started) / 1_000_000;
    }
}
