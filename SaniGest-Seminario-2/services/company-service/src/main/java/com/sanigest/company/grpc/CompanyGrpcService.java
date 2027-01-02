package com.sanigest.company.grpc;

import com.sanigest.company.client.CurrentUserResolver;
import com.sanigest.company.dtos.command.CreateCompanyCommand;
import com.sanigest.company.enums.category.EconomicActivity;
import com.sanigest.company.enums.type.CompanyType;
import com.sanigest.company.mappers.AuditLogGrpcMapper;
import com.sanigest.company.mappers.CompanyInvitationGrpcMapper;
import com.sanigest.company.mappers.CompanyManagementGrpcMapper;
import com.sanigest.company.mappers.CompanyModuleGrpcMapper;
import com.sanigest.company.mappers.CompanySettingsGrpcMapper;
import com.sanigest.company.mappers.SubscriptionGrpcMapper;
import com.sanigest.company.policy.CompanyTaxIdPolicy;
import com.sanigest.company.service.CompanyService;
import com.sanigest.company.utils.facade.CompanyInvitationFacade;
import com.sanigest.company.utils.facade.CompanyManagementFacade;
import com.sanigest.contract.company.v1.*;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.errors.grpc.GrpcUnaryHandler;
import com.sanigest.security.grpc.GrpcSecurityContext;
import com.sanigest.security.jwt.PlatformAccess;
import com.sanigest.validation.ValidationErrors;
import com.sanigest.validation.format.DominicanTaxId;
import io.grpc.stub.StreamObserver;
import java.time.Duration;
import java.util.function.Supplier;
import jakarta.validation.Validator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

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
            var command = new CreateCompanyCommand(request.getName(), legalName,
                DominicanTaxId.normalize(request.getTaxId()),
                    companyType, economicActivity,
                    request.getEmail(), request.getCountry(), request.getProvince(), request.getMunicipality(), request.getCurrency(),
                    request.getAddress(), CompanyModuleGrpcMapper.toChoices(request.getModulesMap(), errors));
            if (request.getLegalName().isBlank() && request.getName().isBlank()) {
                errors.validate(validator, command, "legalName");
            } else {
                errors.validate(validator, command);
            }
            CompanyTaxIdPolicy.findViolation(companyType, command.taxId())
                .ifPresent(problem -> errors.reject("taxId", problem));
            if (errors.hasErrors()) {
                throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
            }
            // SaniGest's accounts only manage the platform: a company is registered with a normal account.
            if (PlatformAccess.isPlatformAccount(GrpcSecurityContext.getJwt())) {
                throw new ServiceException(ErrorCode.PERMISSION_DENIED,
                    "SaniGest accounts cannot register companies");
            }
            // Remote call to User Service outside the CompanyService.create transaction.
            var owner = currentUser.resolve();
            var company = service.create(command, owner.userId());
            return managementMapper.toResponse(company);
        });
    }

    /**
     * Exposes the existing use case. The request's form is validated before querying User Service;
     * {@link CompanyInvitationFacade} resolves the actor (outside the transaction) and
     * {@code CompanyInvitationService} applies authorization, delegation and Transactional Outbox. The response is
     * emitted after the commit: it waits neither for Kafka nor for the email to be sent. No secret data leaves from
     * here.
     */
    @Override
    public void createInvitation(CreateInvitationRequest request, StreamObserver<CompanyInvitationResponse> observer) {
        unary("CreateInvitation", observer,
            () -> invitationMapper.toResponse(invitations.createInvitation(invitationMapper.toCommand(request))),
            new GrpcUnaryHandler.Listener<>() {
                @Override
                public void recordSuccess(CompanyInvitationResponse response, Duration elapsed) {
                    log.info("CreateInvitation: companyId={}, invitationId={}", response.getCompanyId(),
                        response.getId());
                }
            });
    }

    /**
     * Exposes the acceptance. The mapper validates the form (without querying anything);
     * {@link CompanyInvitationFacade} resolves the recipient with the JWT validated by
     * {@code GrpcAuthenticationInterceptor} (outside the transaction) and {@code AcceptInvitationService} applies
     * all the rules. The response is emitted after the commit.
     * <p>
     * The request contains the token: neither the request nor its {@code toString()} is ever logged, and neither is
     * the received {@code invitationId} (it is arbitrary client text until validated).
     */
    @Override
    public void acceptInvitation(AcceptInvitationRequest request, StreamObserver<AcceptInvitationResponse> observer) {
        unary("AcceptInvitation", observer,
            () -> invitationMapper.toResponse(invitations.acceptInvitation(invitationMapper.toCommand(request))),
            new GrpcUnaryHandler.Listener<>() {
                @Override
                public void recordSuccess(AcceptInvitationResponse response, Duration elapsed) {
                    log.info("AcceptInvitation: invitationId={}, companyId={}, membershipId={}",
                        response.getInvitationId(), response.getCompanyId(), response.getMembershipId());
                }
            });
    }

    // ------------------------------------------------------------------------------------------------------------
    // Multi-company queries and distributed authorization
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
            var query = managementMapper.parsePermissions(request);
            return managementMapper.toResponse(management.checkPermissions(query.companyId(), query.permissions()));
        });
    }

    // ------------------------------------------------------------------------------------------------------------
    // Invitations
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
            var target = managementMapper.parseInvitation(request.getCompanyId(), request.getInvitationId());
            return managementMapper.toResponse(management.getInvitation(target.companyId(), target.id()));
        });
    }

    @Override
    public void revokeInvitation(RevokeInvitationRequest request, StreamObserver<CompanyInvitationResponse> observer) {
        unary("RevokeInvitation", observer, () -> {
            var target = managementMapper.parseInvitation(request.getCompanyId(), request.getInvitationId());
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
            var target = managementMapper.parseInvitation(request.getCompanyId(), request.getInvitationId());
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
    // Members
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
            var target = managementMapper.parseMember(request.getCompanyId(), request.getUserId());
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
            var target = managementMapper.parseMember(request.getCompanyId(), request.getUserId());
            return managementMapper.toResponse(management.suspendMember(target.companyId(), target.id()));
        });
    }

    @Override
    public void reactivateMember(MemberActionRequest request, StreamObserver<MembershipResponse> observer) {
        unary("ReactivateMember", observer, () -> {
            var target = managementMapper.parseMember(request.getCompanyId(), request.getUserId());
            return managementMapper.toResponse(management.reactivateMember(target.companyId(), target.id()));
        });
    }

    @Override
    public void removeMember(MemberActionRequest request, StreamObserver<MembershipResponse> observer) {
        unary("RemoveMember", observer, () -> {
            var target = managementMapper.parseMember(request.getCompanyId(), request.getUserId());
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
    // Company settings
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
                .setReceiptPrefix(sender.receiptPrefix()).setShowContact(sender.showContact()).setLanguage(sender.language())
                .addAllEnabledReceiptTypes(sender.receiptTypes().stream().map(Enum::name).toList()).build();
        });
    }

    private static String orEmpty(String value) {
        return value == null ? "" : value;
    }

    /** It does not log the message: it carries company data. Only the resulting version. */
    @Override
    public void updateCompanySettings(UpdateCompanySettingsRequest request,
            StreamObserver<CompanySettingsResponse> observer) {
        unary("UpdateCompanySettings", observer, () -> {
            var update = CompanySettingsGrpcMapper.toUpdate(request);
            return CompanySettingsGrpcMapper.toResponse(management.updateSettings(update.companyId(), update.command()));
        }, new GrpcUnaryHandler.Listener<>() {
            @Override
            public void recordSuccess(CompanySettingsResponse response, Duration elapsed) {
                log.info("UpdateCompanySettings: companyId={}, version={}", response.getCompanyId(), response.getVersion());
            }
        });
    }

    // ------------------------------------------------------------------------------------------------------------
    // Audit log
    // ------------------------------------------------------------------------------------------------------------

    @Override
    public void listAuditLog(ListAuditLogRequest request, StreamObserver<ListAuditLogResponse> observer) {
        unary("ListAuditLog", observer, () -> {
            Long companyId = managementMapper.companyId(request.getCompanyId());
            return AuditLogGrpcMapper.toResponse(companyId,
                management.listAuditLog(companyId, AuditLogGrpcMapper.toQuery(request)));
        });
    }

    // ------------------------------------------------------------------------------------------------------------
    // Modules
    // ------------------------------------------------------------------------------------------------------------

    @Override
    public void listCompanyModules(ListCompanyModulesRequest request, StreamObserver<CompanyModulesResponse> observer) {
        unary("ListCompanyModules", observer, () -> {
            Long companyId = managementMapper.companyId(request.getCompanyId());
            return CompanyModuleGrpcMapper.toResponse(companyId, management.listModules(companyId));
        });
    }

    @Override
    public void updateCompanyModule(UpdateCompanyModuleRequest request, StreamObserver<CompanyModulesResponse> observer) {
        unary("UpdateCompanyModule", observer, () -> {
            Long companyId = managementMapper.companyId(request.getCompanyId());
            var errors = new ValidationErrors();
            var module = CompanyModuleGrpcMapper.toModule(request.getModule(), errors);
            if (errors.hasErrors()) throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
            return CompanyModuleGrpcMapper.toResponse(companyId,
                management.updateModule(companyId, module, request.getEnabled()));
        });
    }

    // ------------------------------------------------------------------------------------------------------------
    // Subscription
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
            var filing = managementMapper.parseFiling(request);
            return managementMapper.toResponse(management.getTaxFilings(filing.companyId(), filing.month()));
        });
    }

    @Override
    public void markTaxFiling(MarkTaxFilingRequest request, StreamObserver<TaxFilingsResponse> observer) {
        unary("MarkTaxFiling", observer, () -> {
            var filing = managementMapper.parseFiling(request);
            return managementMapper.toResponse(
                management.markTaxFiling(filing.companyId(), filing.month(), filing.form(), filing.filedOn()));
        });
    }

    @Override
    public void undoTaxFiling(UndoTaxFilingRequest request, StreamObserver<TaxFilingsResponse> observer) {
        unary("UndoTaxFiling", observer, () -> {
            var filing = managementMapper.parseFiling(request);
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
