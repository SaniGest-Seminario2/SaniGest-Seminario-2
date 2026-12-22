package com.sanigest.customer.repository;

import com.sanigest.customer.entity.Customer;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

/**
 * Todas las consultas reciben {@code companyId}: autorizar no sustituye el filtro por empresa. Las búsquedas con
 * {@link JpaSpecificationExecutor} parten de {@link CustomerSpecifications}, que siempre lo incluye.
 */
public interface CustomerRepository extends JpaRepository<Customer, UUID>, JpaSpecificationExecutor<Customer> {

    boolean existsByCompanyIdAndTaxId(long companyId, String taxId);

    Optional<Customer> findByCompanyIdAndId(long companyId, UUID id);
}
