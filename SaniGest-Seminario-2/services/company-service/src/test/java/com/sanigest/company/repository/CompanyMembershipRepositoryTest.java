package com.sanigest.company.repository;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.company.CompanyServiceApplication;
import com.sanigest.company.entity.Company;
import com.sanigest.company.entity.CompanyMembership;
import com.sanigest.company.enums.category.EconomicActivity;
import com.sanigest.company.enums.permission.CompanyRole;
import com.sanigest.company.enums.status.MembershipStatus;
import com.sanigest.company.enums.type.CompanyType;

import jakarta.persistence.EntityManager;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
// Closes the context (and the connection pool) before Testcontainers stops PostgreSQL.
@DirtiesContext
class CompanyMembershipRepositoryTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    /**
     * Replaces CompanyServiceApplication, whose @Import(SecurityConfig) does not apply to a JPA
     * slice.
     * It registers the same base package for entities and repositories.
     */
    @SpringBootConfiguration
    @AutoConfigurationPackage(basePackageClasses = CompanyServiceApplication.class)
    static class JpaTestConfiguration {}

    @Autowired private CompanyRepository companies;
    @Autowired private CompanyMembershipRepository memberships;
    @Autowired private EntityManager entityManager;

    @Test
    void persistsValidMembershipAsActiveWithRoleAndAuditDates() {
        var company = company("Acme");
        var userId = UUID.randomUUID();

        var saved = memberships.saveAndFlush(new CompanyMembership(company, userId, CompanyRole.CASHIER));
        entityManager.clear();

        var found = memberships.findById(saved.getId()).orElseThrow();
        assertNotNull(found.getId());
        assertEquals(company.getId(), found.getCompany().getId());
        assertEquals(userId, found.getUserId());
        assertEquals(CompanyRole.CASHIER, found.getRole());
        assertEquals(MembershipStatus.ACTIVE, found.getStatus());
        assertNotNull(found.getCreatedAt());
        assertNotNull(found.getUpdatedAt());
        assertFalse(found.getUpdatedAt().isBefore(found.getCreatedAt()));
    }

    @Test
    void newMembershipStartsActive() {
        var membership = new CompanyMembership(company("Acme"), UUID.randomUUID(), CompanyRole.VIEWER);
        assertEquals(MembershipStatus.ACTIVE, membership.getStatus());
    }

    @Test
    void rejectsMissingRequiredData() {
        var company = company("Acme");
        var userId = UUID.randomUUID();
        assertThrows(NullPointerException.class, () -> new CompanyMembership(null, userId, CompanyRole.OWNER));
        assertThrows(NullPointerException.class, () -> new CompanyMembership(company, null, CompanyRole.OWNER));
        assertThrows(NullPointerException.class, () -> new CompanyMembership(company, userId, null));
    }

    @Test
    void rejectsDuplicateMembershipForSameCompanyAndUser() {
        var company = company("Acme");
        var userId = UUID.randomUUID();
        memberships.saveAndFlush(new CompanyMembership(company, userId, CompanyRole.OWNER));

        assertThrows(DataIntegrityViolationException.class,
            () -> memberships.saveAndFlush(new CompanyMembership(company, userId, CompanyRole.VIEWER)));
    }

    @Test
    void userCanBelongToSeveralCompaniesWithDifferentRoles() {
        var userId = UUID.randomUUID();
        var firstCompany = company("A");
        var secondCompany = company("B");
        var company = company("C");
        memberships.saveAllAndFlush(List.of(
            new CompanyMembership(firstCompany, userId, CompanyRole.OWNER),
            new CompanyMembership(secondCompany, userId, CompanyRole.CASHIER),
            new CompanyMembership(company, userId, CompanyRole.ACCOUNTANT)));
        entityManager.clear();

        assertEquals(CompanyRole.OWNER,
            memberships.findByCompanyIdAndUserId(firstCompany.getId(), userId).orElseThrow().getRole());
        assertEquals(CompanyRole.CASHIER,
            memberships.findByCompanyIdAndUserId(secondCompany.getId(), userId).orElseThrow().getRole());
        assertEquals(CompanyRole.ACCOUNTANT,
            memberships.findByCompanyIdAndUserId(company.getId(), userId).orElseThrow().getRole());
        assertEquals(3, memberships.findActiveByUserId(userId).size());
    }

    @Test
    void companyCanHaveSeveralUsers() {
        var company = company("Acme");
        var owner = UUID.randomUUID();
        var cashier = UUID.randomUUID();
        memberships.saveAllAndFlush(List.of(
            new CompanyMembership(company, owner, CompanyRole.OWNER),
            new CompanyMembership(company, cashier, CompanyRole.CASHIER)));

        assertTrue(memberships.existsByCompanyIdAndUserId(company.getId(), owner));
        assertTrue(memberships.existsByCompanyIdAndUserId(company.getId(), cashier));
        assertEquals(2, memberships.findByCompanyId(company.getId(), PageRequest.of(0, 10)).getTotalElements());
    }

    @Test
    void lookupsByCompanyAndUserReturnEmptyWhenNotMember() {
        var company = company("Acme");
        var stranger = UUID.randomUUID();
        memberships.saveAndFlush(new CompanyMembership(company, UUID.randomUUID(), CompanyRole.OWNER));

        assertTrue(memberships.findByCompanyIdAndUserId(company.getId(), stranger).isEmpty());
        assertFalse(memberships.existsByCompanyIdAndUserId(company.getId(), stranger));
        assertFalse(memberships.hasActiveMembership(company.getId(), stranger));
    }

    @Test
    void activeQueriesIgnoreSuspendedAndInactiveMemberships() {
        var userId = UUID.randomUUID();
        var active = company("Active");
        var suspended = company("Suspended");
        var inactive = company("Inactive");
        memberships.saveAllAndFlush(List.of(
            new CompanyMembership(active, userId, CompanyRole.ADMIN),
            new CompanyMembership(suspended, userId, CompanyRole.BILLER),
            new CompanyMembership(inactive, userId, CompanyRole.VIEWER)));
        setStatus(suspended, userId, MembershipStatus.SUSPENDED);
        setStatus(inactive, userId, MembershipStatus.INACTIVE);

        var activeMemberships = memberships.findActiveByUserId(userId);
        assertEquals(1, activeMemberships.size());
        assertEquals(active.getId(), activeMemberships.getFirst().getCompany().getId());

        assertTrue(memberships.findActiveByCompanyIdAndUserId(active.getId(), userId).isPresent());
        assertTrue(memberships.findActiveByCompanyIdAndUserId(suspended.getId(), userId).isEmpty());
        assertTrue(memberships.hasActiveMembership(active.getId(), userId));
        assertFalse(memberships.hasActiveMembership(suspended.getId(), userId));
        assertFalse(memberships.hasActiveMembership(inactive.getId(), userId));
        assertTrue(memberships.existsByCompanyIdAndUserId(suspended.getId(), userId));
    }

    @Test
    void paginatesCompanyMembers() {
        var company = company("Acme");
        var other = company("Other");
        for (int i = 0; i < 5; i++) {
            memberships.save(new CompanyMembership(company, UUID.randomUUID(), CompanyRole.VIEWER));
        }
        memberships.saveAndFlush(new CompanyMembership(other, UUID.randomUUID(), CompanyRole.OWNER));

        var pageable = PageRequest.of(0, 2, Sort.by("createdAt", "id"));
        var first = memberships.findByCompanyId(company.getId(), pageable);
        var last = memberships.findByCompanyId(company.getId(), PageRequest.of(2, 2, Sort.by("createdAt", "id")));

        assertEquals(5, first.getTotalElements());
        assertEquals(3, first.getTotalPages());
        assertEquals(2, first.getContent().size());
        assertEquals(1, last.getContent().size());
        assertTrue(first.getContent().stream()
            .allMatch(membership -> membership.getCompany().getId().equals(company.getId())));
    }

    private Company company(String name) {
        return companies.saveAndFlush(new Company(name, name + " SRL", "123456789", CompanyType.PERSONA_JURIDICA,
            EconomicActivity.SERVICIOS, "contacto@example.com", "DO", "Santo Domingo", "Santo Domingo Este", "DOP",
            "Calle principal 1", UUID.randomUUID()));
    }

    /** There are no status transitions in the domain yet: it is adjusted directly in the test database. */
    private void setStatus(Company company, UUID userId, MembershipStatus status) {
        entityManager.createQuery(
                "update CompanyMembership m set m.status = :status where m.company.id = :companyId and m.userId = :userId")
            .setParameter("status", status)
            .setParameter("companyId", company.getId())
            .setParameter("userId", userId)
            .executeUpdate();
        entityManager.clear();
    }
}
