package com.sanigest.company.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.sanigest.company.dtos.CompanyRequest;
import com.sanigest.company.entity.CompanyMembership;
import com.sanigest.company.enums.CompanyRole;
import com.sanigest.company.enums.CompanyType;
import com.sanigest.company.enums.EconomicActivity;
import com.sanigest.company.enums.MembershipStatus;
import com.sanigest.company.repository.CompanyMembershipRepository;
import com.sanigest.company.repository.CompanyRepository;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

class CompanyServiceTest {

    private static final UUID OWNER = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");

    private final CompanyRepository companies = mock(CompanyRepository.class);
    private final CompanyMembershipRepository memberships = mock(CompanyMembershipRepository.class);
    private final CompanyService service = new CompanyService(companies, memberships);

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

        // Solo guarda la nueva membresía: no consulta membresías ni roles previos del usuario.
        verify(memberships).save(any());
        verifyNoMoreInteractions(memberships);
    }

    @Test
    void rejectsMissingOwnerWithoutPersisting() {
        assertThrows(NullPointerException.class, () -> service.create(request(), null));
        verifyNoInteractions(companies, memberships);
    }

    @Test
    void propagatesMembershipFailureSoTheTransactionRollsBack() {
        when(companies.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(memberships.save(any())).thenThrow(new IllegalStateException("fallo de persistencia"));

        assertThrows(IllegalStateException.class, () -> service.create(request(), OWNER));
    }

    static CompanyRequest request() {
        return new CompanyRequest("Acme", "Acme SRL", "123456789", CompanyType.PERSONA_JURIDICA,
            EconomicActivity.SERVICIOS, "contacto@example.com", "Santo Domingo", "Santo Domingo Este", "DOP",
            "Calle principal 1");
    }
}
