package com.sanigest.company.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import com.sanigest.company.dtos.command.CreateCompanyCommand;
import com.sanigest.company.entity.CompanyMembership;
import com.sanigest.company.enums.category.EconomicActivity;
import com.sanigest.company.enums.permission.CompanyRole;
import com.sanigest.company.enums.status.MembershipStatus;
import com.sanigest.company.enums.type.CompanyType;
import com.sanigest.company.repository.CompanyMembershipRepository;
import com.sanigest.company.repository.CompanyRepository;

import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

class CompanyServiceTest {

    private static final UUID OWNER = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");

    private final CompanyRepository companies = mock(CompanyRepository.class);
    private final CompanyMembershipRepository memberships = mock(CompanyMembershipRepository.class);
    private final AuditService audit = mock(AuditService.class);
    private final CompanyService service = new CompanyService(companies, memberships, audit, mock(SubscriptionService.class),
        mock(CompanyModuleService.class));

    @org.junit.jupiter.api.BeforeEach
    void membershipSaveReturnsTheEntity() {
        // Like JPA: save returns the managed entity (its id is used in the audit).
        when(memberships.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void createsCompanyAndActiveOwnerMembershipForInternalUser() {
        when(companies.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        var company = service.create(request(), OWNER);

        assertEquals("Acme", company.getName());
        assertEquals(OWNER.toString(), company.getOwnerId());

        InOrder order = inOrder(companies, memberships);
        order.verify(companies).save(company);
        var membership = ArgumentCaptor.forClass(CompanyMembership.class);
        order.verify(memberships).save(membership.capture());
        assertSame(company, membership.getValue().getCompany());
        assertEquals(OWNER, membership.getValue().getUserId());
        assertEquals(CompanyRole.OWNER, membership.getValue().getRole());
        assertEquals(MembershipStatus.ACTIVE, membership.getValue().getStatus());
    }

    @Test
    void doesNotRequireExistingCompanyRoles() {
        when(companies.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        service.create(request(), OWNER);

        // It only saves the new membership: it queries neither memberships nor the user's previous roles.
        verify(memberships).save(any());
        verifyNoMoreInteractions(memberships);
    }

    @Test
    void auditsTheCreationInTheSameTransactionAsTheOwnerMembership() {
        when(companies.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        service.create(request(), OWNER);

        InOrder order = inOrder(memberships, audit);
        order.verify(memberships).save(any());
        order.verify(audit).record(eq(com.sanigest.company.enums.action.AuditAction.COMPANY_CREATED), eq(OWNER), any(), eq(OWNER),
            eq("MEMBERSHIP"), any(), eq("role=OWNER"));
    }

    @Test
    void rejectsMissingOwnerWithoutPersisting() {
        assertThrows(NullPointerException.class, () -> service.create(request(), null));
        verifyNoInteractions(companies, memberships, audit);
    }

    @Test
    void propagatesMembershipFailureSoTheTransactionRollsBack() {
        when(companies.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(memberships.save(any())).thenThrow(new IllegalStateException("persistence failure"));

        assertThrows(IllegalStateException.class, () -> service.create(request(), OWNER));
    }

    static CreateCompanyCommand request() {
        return new CreateCompanyCommand("Acme", "Acme SRL", "123456789", CompanyType.PERSONA_JURIDICA,
            EconomicActivity.SERVICIOS, "contacto@example.com", "DO", "Santo Domingo", "Santo Domingo Este", "DOP",
            "Calle principal 1", Map.of());
    }
}
