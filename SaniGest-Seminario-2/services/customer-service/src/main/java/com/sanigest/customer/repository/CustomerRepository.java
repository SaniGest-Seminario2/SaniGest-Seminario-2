package com.sanigest.customer.repository;

import com.sanigest.customer.entity.Customer;

import jakarta.persistence.LockModeType;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Todas las consultas reciben {@code companyId}: autorizar no sustituye el filtro por empresa. Las búsquedas con
 * {@link JpaSpecificationExecutor} parten de {@link CustomerSpecifications}, que siempre lo incluye.
 */
public interface CustomerRepository extends JpaRepository<Customer, UUID>, JpaSpecificationExecutor<Customer> {

    boolean existsByCompanyIdAndTaxId(long companyId, String taxId);

    boolean existsByCompanyIdAndTaxIdAndIdNot(long companyId, String taxId, UUID id);

    Optional<Customer> findByCompanyIdAndId(long companyId, UUID id);

    /** {@code FOR UPDATE}: dos ediciones simultáneas se serializan y la segunda ve la versión nueva (409). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM Customer c WHERE c.companyId = :companyId AND c.id = :id")
    Optional<Customer> findByCompanyIdAndIdForUpdate(@Param("companyId") long companyId, @Param("id") UUID id);
}
