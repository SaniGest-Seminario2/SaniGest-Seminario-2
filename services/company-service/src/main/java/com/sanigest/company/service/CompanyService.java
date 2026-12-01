package com.sanigest.company.service;

import com.sanigest.company.controller.CompanyRequest;
import com.sanigest.company.entity.Company;
import com.sanigest.company.repository.CompanyRepository;
import org.springframework.stereotype.Service;

@Service
public class CompanyService {
    private final CompanyRepository repository;
    public CompanyService(CompanyRepository repository) { this.repository = repository; }
    public Company create(CompanyRequest request, String ownerId) {
        return repository.save(new Company(request.name(), request.legalName(), request.taxId(), request.companyType(), request.economicActivity(), request.email(), request.province(), request.municipality(), request.currency(), request.address(), ownerId));
    }
}
