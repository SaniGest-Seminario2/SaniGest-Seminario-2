package com.sanigest.customer.repository;

import com.sanigest.customer.entity.Customer;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/** Todas las consultas reciben {@code companyId}: autorizar no sustituye el filtro por empresa. */
public interface CustomerRepository extends JpaRepository<Customer, UUID> {

    boolean existsByCompanyIdAndTaxId(long companyId, String taxId);
}
