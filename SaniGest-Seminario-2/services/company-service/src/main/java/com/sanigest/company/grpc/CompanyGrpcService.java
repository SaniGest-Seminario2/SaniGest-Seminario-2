package com.sanigest.company.grpc;

import com.sanigest.company.dtos.CompanyRequest;
import com.sanigest.company.enums.CompanyType;
import com.sanigest.company.enums.EconomicActivity;
import com.sanigest.company.service.CompanyInvitationFacade;
import com.sanigest.company.policy.CompanyTaxIdPolicy;
import com.sanigest.company.service.CompanyService;
import com.sanigest.company.client.CurrentUserResolver;
import com.sanigest.contract.company.v1.*;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.GrpcUnaryHandler;
import com.sanigest.errors.ServiceException;
import com.sanigest.security.grpc.GrpcSecurityContext;
import com.sanigest.security.jwt.PlatformAccess;
import com.sanigest.validation.DominicanTaxId;
import com.sanigest.validation.ValidationErrors;
import io.grpc.stub.StreamObserver;
import java.time.Duration;
import java.util.function.Supplier;
import jakarta.validation.Validator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import com.sanigest.company.mappers.CompanyInvitationGrpcMapper;
import com.sanigest.company.mappers.CompanyManagementGrpcMapper;
import com.sanigest.company.mappers.CompanySettingsGrpcMapper;
import com.sanigest.company.mappers.SubscriptionGrpcMapper;
import com.sanigest.company.service.CompanyManagementFacade;

@Component
public class CompanyGrpcService extends CompanyServiceGrpc.CompanyServiceImplBase {
    private static final Logger log = LoggerFactory.getLogger(CompanyGrpcService.class);
    private final CompanyService service;
    private final Validator validator;
    private final CurrentUserResolver currentUser;
    private final CompanyInvitationFacade invitations;
    private final CompanyInvitationGrpcMapper invitationMapper;
    private final CompanyManagementFacade management;
    private final CompanyManagementGrpcMapper managementMapper;

    public CompanyGrpcService(CompanyService service, Validator validator, CurrentUserResolver currentUser,
            CompanyInvitationFacade invitations, CompanyInvitationGrpcMapper invitationMapper,
            CompanyManagementFacade management, CompanyManagementGrpcMapper managementMapper) {
        this.service = service;
        this.validator = validator;
        this.currentUser = currentUser;
        this.invitations = invitations;
        this.invitationMapper = invitationMapper;
        this.management = management;
        this.managementMapper = managementMapper;
    }

    @Override
    public void createCompany(CreateCompanyRequest request, StreamObserver<CompanyResponse> observer) {
        unary("CreateCompany", observer, () -> {
            var errors = new ValidationErrors();
            var companyType = errors.parseEnum(CompanyType.class, request.getCompanyType(), "companyType");
            var economicActivity = errors.parseEnum(EconomicActivity.class, request.getEconomicActivity(),
                    "economicActivity");
            var legalName = request.getLegalName().isBlank() ? request.getName() : request.getLegalName();
            var dto = new CompanyRequest(request.getName(), legalName, DominicanTaxId.normalize(request.getTaxId()),
                    companyType, economicActivity,
                    request.getEmail(), request.getProvince(), request.getMunicipality(), request.getCurrency(),
                    request.getAddress());
            if (request.getLegalName().isBlank() && request.getName().isBlank()) {
                errors.validate(validator, dto, "legalName");
            } else {
                errors.validate(validator, dto);
            }
            CompanyTaxIdPolicy.violation(companyType, dto.taxId()).ifPresent(m -> errors.reject("taxId", m));
            if (errors.hasErrors()) {
                throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
            }
            // Las cuentas de SaniGest solo administran la plataforma: una empresa se registra con una cuenta normal.
            if (PlatformAccess.isPlatformAccount(GrpcSecurityContext.getJwt())) {
                throw new ServiceException(ErrorCode.PERMISSION_DENIED,
                    "Las cuentas de SaniGest no registran empresas. Usa otra cuenta");
            }
            // Llamada remota a User Service fuera de la transacción de CompanyService.create.
            var owner = currentUser.resolve();
            var company = service.create(dto, owner.userId());
            return CompanyResponse.newBuilder().setId(company.getId()).setName(company.getName())
                .setLegalName(company.getLegalName()).setTaxId(company.getTaxId())
                .setCompanyType(company.getCompanyType().name())
                .setEconomicActivity(company.getEconomicActivity().name()).setEmail(company.getEmail())
                .setProvince(company.getProvince())
                .setMunicipality(company.getMunicipality()).setCurrency(company.getCurrency())
                .setAddress(company.getAddress())
                .setOwnerId(company.getOwnerId()).build();
        });
    }

    /**
     * Expone el caso de uso existente. La forma de la solicitud se valida antes de consultar User Service;
     * {@link CompanyInvitationFacade} resuelve al actor (fuera de la transacción) y {@code CompanyInvitationService}
     * aplica autorización, delegación y Transactional Outbox. La respuesta se emite después del commit: no espera
     * a Kafka ni al envío del correo. Ningún dato secreto sale de aquí.
     */
    @Override
    public void createInvitation(CreateInvitationRequest request, StreamObserver<CompanyInvitationResponse> observer) {
        unary("CreateInvitation", observer,
            () -> invitationMapper.toResponse(invitations.createInvitation(invitationMapper.toCommand(request))),
            new GrpcUnaryHandler.Listener<>() {
                @Override
                public void succeeded(CompanyInvitationResponse response, Duration elapsed) {
                    log.info("CreateInvitation: companyId={}, invitationId={}", response.getCompanyId(),
                        response.getId());
                }
            });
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
        unary("AcceptInvitation", observer,
            () -> invitationMapper.toResponse(invitations.acceptInvitation(invitationMapper.toCommand(request))),
            new GrpcUnaryHandler.Listener<>() {
                @Override
                public void succeeded(AcceptInvitationResponse response, Duration elapsed) {
                    log.info("AcceptInvitation: invitationId={}, companyId={}, membershipId={}",
                        response.getInvitationId(), response.getCompanyId(), response.getMembershipId());
                }
            });
    }

    // ------------------------------------------------------------------------------------------------------------
    // Consultas multiempresa y autorización distribuida
    // ------------------------------------------------------------------------------------------------------------

    @Override
    public void getCompany(GetCompanyRequest request, StreamObserver<CompanyResponse> observer) {
        unary("GetCompany", observer, () -> managementMapper.toResponse(
            management.getCompany(managementMapper.companyId(request.getCompanyId()))));
    }

    @Override
    public void listMyCompanies(ListMyCompaniesRequest request, StreamObserver<ListMyCompaniesResponse> observer) {
        unary("ListMyCompanies", observer, () -> managementMapper.toResponse(management.listMyCompanies()));
    }

    @Override
    public void getMyMembership(GetMyMembershipRequest request, StreamObserver<MembershipResponse> observer) {
        unary("GetMyMembership", observer, () -> managementMapper.toResponse(
            management.getMyMembership(managementMapper.companyId(request.getCompanyId()))));
    }

    @Override
    public void getMyPermissions(GetMyPermissionsRequest request,
            StreamObserver<EffectivePermissionsResponse> observer) {
        unary("GetMyPermissions", observer, () -> managementMapper.toResponse(
            management.getMyPermissions(managementMapper.companyId(request.getCompanyId()))));
    }

    @Override
    public void checkPermissions(CheckPermissionsRequest request, StreamObserver<CheckPermissionsResponse> observer) {
        unary("CheckPermissions", observer, () -> {
            var query = managementMapper.permissions(request);
            return managementMapper.toResponse(management.checkPermissions(query.companyId(), query.permissions()));
        });
    }

    // ------------------------------------------------------------------------------------------------------------
    // Invitaciones
    // ------------------------------------------------------------------------------------------------------------

    @Override
    public void listInvitations(ListInvitationsRequest request, StreamObserver<ListInvitationsResponse> observer) {
        unary("ListInvitations", observer, () -> {
            var query = managementMapper.invitationQuery(request);
            return managementMapper.toInvitationsResponse(management.listInvitations(request.getCompanyId(), query));
        });
    }

    @Override
    public void getInvitation(GetInvitationRequest request, StreamObserver<CompanyInvitationResponse> observer) {
        unary("GetInvitation", observer, () -> {
            var target = managementMapper.invitation(request.getCompanyId(), request.getInvitationId());
            return managementMapper.toResponse(management.getInvitation(target.companyId(), target.id()));
        });
    }

    @Override
    public void revokeInvitation(RevokeInvitationRequest request, StreamObserver<CompanyInvitationResponse> observer) {
        unary("RevokeInvitation", observer, () -> {
            var target = managementMapper.invitation(request.getCompanyId(), request.getInvitationId());
            return managementMapper.toResponse(management.revokeInvitation(target.companyId(), target.id()));
        });
    }

    @Override
    public void declineInvitation(DeclineInvitationRequest request, StreamObserver<DeclineInvitationResponse> observer) {
        unary("DeclineInvitation", observer, () -> managementMapper.toResponse(
            management.declineInvitation(managementMapper.invitationId(request.getInvitationId()))));
    }

    @Override
    public void resendInvitation(ResendInvitationRequest request, StreamObserver<CompanyInvitationResponse> observer) {
        unary("ResendInvitation", observer, () -> {
            var target = managementMapper.invitation(request.getCompanyId(), request.getInvitationId());
            return managementMapper.toResponse(management.resendInvitation(target.companyId(), target.id()));
        });
    }

    @Override
    public void listMyInvitations(ListMyInvitationsRequest request,
            StreamObserver<ListMyInvitationsResponse> observer) {
        unary("ListMyInvitations", observer,
            () -> managementMapper.toMyInvitationsResponse(management.listMyInvitations()));
    }

    // ------------------------------------------------------------------------------------------------------------
    // Miembros
    // ------------------------------------------------------------------------------------------------------------

    @Override
    public void listMembers(ListMembersRequest request, StreamObserver<ListMembersResponse> observer) {
        unary("ListMembers", observer, () -> {
            var query = managementMapper.memberQuery(request);
            return managementMapper.toMembersResponse(management.listMembers(request.getCompanyId(), query));
        });
    }

    @Override
    public void getMember(GetMemberRequest request, StreamObserver<MembershipResponse> observer) {
        unary("GetMember", observer, () -> {
            var target = managementMapper.member(request.getCompanyId(), request.getUserId());
            return managementMapper.toResponse(management.getMember(target.companyId(), target.id()));
        });
    }

    @Override
    public void updateMemberRole(UpdateMemberRoleRequest request, StreamObserver<MembershipResponse> observer) {
        unary("UpdateMemberRole", observer, () -> {
            var change = managementMapper.roleChange(request);
            return managementMapper.toResponse(
                management.updateMemberRole(change.companyId(), change.userId(), change.role()));
        });
    }

    @Override
    public void suspendMember(MemberActionRequest request, StreamObserver<MembershipResponse> observer) {
        unary("SuspendMember", observer, () -> {
            var target = managementMapper.member(request.getCompanyId(), request.getUserId());
            return managementMapper.toResponse(management.suspendMember(target.companyId(), target.id()));
        });
    }

    @Override
    public void reactivateMember(MemberActionRequest request, StreamObserver<MembershipResponse> observer) {
        unary("ReactivateMember", observer, () -> {
            var target = managementMapper.member(request.getCompanyId(), request.getUserId());
            return managementMapper.toResponse(management.reactivateMember(target.companyId(), target.id()));
        });
    }

    @Override
    public void removeMember(MemberActionRequest request, StreamObserver<MembershipResponse> observer) {
        unary("RemoveMember", observer, () -> {
            var target = managementMapper.member(request.getCompanyId(), request.getUserId());
            return managementMapper.toResponse(management.removeMember(target.companyId(), target.id()));
        });
    }

    @Override
    public void transferOwnership(TransferOwnershipRequest request,
            StreamObserver<TransferOwnershipResponse> observer) {
        unary("TransferOwnership", observer, () -> {
            var target = managementMapper.transfer(request);
            return managementMapper.toResponse(management.transferOwnership(target.companyId(), target.id()));
        });
    }

    // ------------------------------------------------------------------------------------------------------------
    // Configuración de la empresa
    // ------------------------------------------------------------------------------------------------------------

    @Override
    public void getCompanySettings(GetCompanySettingsRequest request, StreamObserver<CompanySettingsResponse> observer) {
        unary("GetCompanySettings", observer, () -> CompanySettingsGrpcMapper.toResponse(
            management.getSettings(managementMapper.companyId(request.getCompanyId()))));
    }

    @Override
    public void getInvoiceSender(GetInvoiceSenderRequest request, StreamObserver<InvoiceSenderResponse> observer) {
        unary("GetInvoiceSender", observer, () -> {
            var sender = management.getInvoiceSender(managementMapper.companyId(request.getCompanyId()));
            return InvoiceSenderResponse.newBuilder().setCompanyId(sender.companyId())
                .setDisplayName(sender.displayName()).setEmail(sender.email())
                .setEmailInvoiceOnIssue(sender.emailInvoiceOnIssue())
                .setInvoiceFooter(sender.invoiceFooter() == null ? "" : sender.invoiceFooter())
                .setTaxId(sender.taxId()).setElectronicInvoicing(sender.electronicInvoicing())
                .setLegalName(orEmpty(sender.legalName())).setAddress(orEmpty(sender.address()))
                .setMunicipality(orEmpty(sender.municipality())).setProvince(orEmpty(sender.province()))
                .setQuotePrefix(orEmpty(sender.quotePrefix()))
                .setCollectionReminders(sender.collectionReminders())
                .setBankReconciliation(sender.bankReconciliation())
                .setReceiptPrefix(sender.receiptPrefix()).setShowContact(sender.showContact())
                .addAllEnabledReceiptTypes(sender.receiptTypes().stream().map(Enum::name).toList()).build();
        });
    }

    private static String orEmpty(String value) {
        return value == null ? "" : value;
    }

    /** No registra el mensaje: trae datos de la empresa. Solo la versión resultante. */
    @Override
    public void updateCompanySettings(UpdateCompanySettingsRequest request,
            StreamObserver<CompanySettingsResponse> observer) {
        unary("UpdateCompanySettings", observer, () -> {
            var update = CompanySettingsGrpcMapper.toUpdate(request);
            return CompanySettingsGrpcMapper.toResponse(management.updateSettings(update.companyId(), update.command()));
        }, new GrpcUnaryHandler.Listener<>() {
            @Override
            public void succeeded(CompanySettingsResponse response, Duration elapsed) {
                log.info("UpdateCompanySettings: companyId={}, version={}", response.getCompanyId(), response.getVersion());
            }
        });
    }

    // ------------------------------------------------------------------------------------------------------------
    // Suscripción
    // ------------------------------------------------------------------------------------------------------------

    @Override
    public void getSubscription(GetSubscriptionRequest request, StreamObserver<SubscriptionResponse> observer) {
        unary("GetSubscription", observer, () -> SubscriptionGrpcMapper.toResponse(
            management.getSubscription(managementMapper.companyId(request.getCompanyId()))));
    }

    @Override
    public void startSubscriptionCheckout(StartSubscriptionCheckoutRequest request,
            StreamObserver<SubscriptionCheckoutResponse> observer) {
        unary("StartSubscriptionCheckout", observer, () -> SubscriptionGrpcMapper.toResponse(
            management.startSubscriptionCheckout(managementMapper.companyId(request.getCompanyId()),
                SubscriptionGrpcMapper.plan(request.getPlan()))));
    }

    @Override
    public void confirmSubscriptionCheckout(ConfirmSubscriptionCheckoutRequest request,
            StreamObserver<ConfirmSubscriptionCheckoutResponse> observer) {
        unary("ConfirmSubscriptionCheckout", observer, () -> SubscriptionGrpcMapper.toResponse(
            management.confirmSubscriptionCheckout(managementMapper.companyId(request.getCompanyId()),
                SubscriptionGrpcMapper.checkoutId(request.getCheckoutId()), request.getPaymentResult())));
    }

    @Override
    public void updateSubscriptionRenewal(UpdateSubscriptionRenewalRequest request,
            StreamObserver<SubscriptionResponse> observer) {
        unary("UpdateSubscriptionRenewal", observer, () -> SubscriptionGrpcMapper.toResponse(
            management.updateSubscriptionRenewal(managementMapper.companyId(request.getCompanyId()),
                request.getAutoRenew(), SubscriptionGrpcMapper.plan(request.getPlan()))));
    }

    @Override
    public void getMonthClosing(GetMonthClosingRequest request, StreamObserver<MonthClosingResponse> observer) {
        unary("GetMonthClosing", observer, () -> managementMapper.toResponse(
            management.getMonthClosing(managementMapper.companyId(request.getCompanyId()))));
    }

    @Override
    public void closeMonth(CloseMonthRequest request, StreamObserver<MonthClosingResponse> observer) {
        unary("CloseMonth", observer, () -> {
            var month = managementMapper.close(request);
            return managementMapper.toResponse(management.closeMonth(month.companyId(), month.month()));
        });
    }

    @Override
    public void reopenMonth(ReopenMonthRequest request, StreamObserver<MonthClosingResponse> observer) {
        unary("ReopenMonth", observer, () -> {
            var month = managementMapper.reopen(request);
            return managementMapper.toResponse(
                management.reopenMonth(month.companyId(), month.month(), month.reason()));
        });
    }

    @Override
    public void getTaxFilings(GetTaxFilingsRequest request, StreamObserver<TaxFilingsResponse> observer) {
        unary("GetTaxFilings", observer, () -> {
            var filing = managementMapper.filing(request);
            return managementMapper.toResponse(management.getTaxFilings(filing.companyId(), filing.month()));
        });
    }

    @Override
    public void markTaxFiling(MarkTaxFilingRequest request, StreamObserver<TaxFilingsResponse> observer) {
        unary("MarkTaxFiling", observer, () -> {
            var filing = managementMapper.filing(request);
            return managementMapper.toResponse(
                management.markTaxFiling(filing.companyId(), filing.month(), filing.form(), filing.filedOn()));
        });
    }

    @Override
    public void undoTaxFiling(UndoTaxFilingRequest request, StreamObserver<TaxFilingsResponse> observer) {
        unary("UndoTaxFiling", observer, () -> {
            var filing = managementMapper.filing(request);
            return managementMapper.toResponse(
                management.undoTaxFiling(filing.companyId(), filing.month(), filing.form()));
        });
    }

    @Override
    public void contactSupport(ContactSupportRequest request, StreamObserver<ContactSupportResponse> observer) {
        unary("ContactSupport", observer, () -> {
            management.contactSupport(managementMapper.companyId(request.getCompanyId()), request.getMessage());
            return ContactSupportResponse.getDefaultInstance();
        });
    }

    @Override
    public void useAssistantQuestion(UseAssistantQuestionRequest request, StreamObserver<AssistantUsageResponse> observer) {
        unary("UseAssistantQuestion", observer, () -> {
            management.useAssistantQuestion(managementMapper.companyId(request.getCompanyId()));
            return AssistantUsageResponse.getDefaultInstance();
        });
    }

    @Override
    public void returnAssistantQuestion(ReturnAssistantQuestionRequest request,
            StreamObserver<AssistantUsageResponse> observer) {
        unary("ReturnAssistantQuestion", observer, () -> {
            management.returnAssistantQuestion(managementMapper.companyId(request.getCompanyId()));
            return AssistantUsageResponse.getDefaultInstance();
        });
    }

    private <T> void unary(String operation, StreamObserver<T> observer, Supplier<T> call) {
        GrpcUnaryHandler.unary(log, operation, observer, call);
    }

    private <T> void unary(String operation, StreamObserver<T> observer, Supplier<T> call,
            GrpcUnaryHandler.Listener<T> listener) {
        GrpcUnaryHandler.unary(log, operation, observer, call, listener);
    }
}
