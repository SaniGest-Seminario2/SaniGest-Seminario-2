package com.sanigest.company.service;

import com.sanigest.company.dtos.command.CreateCompanyCommand;
import com.sanigest.company.entity.Company;
import com.sanigest.company.entity.CompanyMembership;
import com.sanigest.company.enums.action.AuditAction;
import com.sanigest.company.enums.permission.CompanyRole;
import com.sanigest.company.repository.CompanyMembershipRepository;
import com.sanigest.company.repository.CompanyRepository;

import java.util.Objects;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CompanyService {
    private final CompanyRepository repository;
    private final CompanyMembershipRepository memberships;
    private final AuditService audit;
    private final SubscriptionService subscriptions;

    public CompanyService(CompanyRepository repository, CompanyMembershipRepository memberships, AuditService audit,
            SubscriptionService subscriptions) {
        this.subscriptions = subscriptions;
        this.repository = repository;
        this.memberships = memberships;
        this.audit = audit;
    }

    /**
     * Creates the company, its creator's OWNER membership (ACTIVE) and its free trial in a single local
     * transaction. {@code ownerId} is the internal UUID resolved by User Service before invoking this method:
     * no remote calls are made here.
     */
    @Transactional
    public Company create(CreateCompanyCommand command, UUID ownerId) {
        Objects.requireNonNull(ownerId, "ownerId");
        var company = repository.save(new Company(command.name(), command.legalName(), command.taxId(),
            command.companyType(), command.economicActivity(), command.email(), command.country(), command.province(),
            command.municipality(), command.currency(), command.address(), ownerId));
        var owner = memberships.save(new CompanyMembership(company, ownerId, CompanyRole.OWNER));
        audit.record(AuditAction.COMPANY_CREATED, ownerId, company.getId(), ownerId, "MEMBERSHIP", owner.getId(),
            "role=OWNER");
        subscriptions.startTrial(company);
        return company;
    }
}
