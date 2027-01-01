package com.sanigest.customer.repository;

import com.sanigest.customer.entity.Customer;
import com.sanigest.customer.utils.specification.CustomerSpecifications;

import jakarta.persistence.LockModeType;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Every query takes {@code companyId}: authorizing does not replace the company filter. Searches with
 * {@link JpaSpecificationExecutor} start from {@link CustomerSpecifications}, which always includes it.
 */
public interface CustomerRepository extends JpaRepository<Customer, UUID>, JpaSpecificationExecutor<Customer> {

    boolean existsByCompanyIdAndTaxId(long companyId, String taxId);

    boolean existsByCompanyIdAndTaxIdAndIdNot(long companyId, String taxId, UUID id);

    @Query("SELECT c.taxId FROM Customer c WHERE c.companyId = :companyId AND c.taxId IN :taxIds")
    Set<String> findExistingTaxIds(@Param("companyId") long companyId, @Param("taxIds") Collection<String> taxIds);

    /** @param names in lowercase, as it returns them */
    @Query("SELECT LOWER(c.fullName) FROM Customer c WHERE c.companyId = :companyId AND LOWER(c.fullName) IN :names")
    Set<String> findExistingNames(@Param("companyId") long companyId, @Param("names") Collection<String> names);

    /** @param names in lowercase */
    @Query("""
        SELECT c FROM Customer c WHERE c.companyId = :companyId
          AND (c.taxId IN :taxIds OR LOWER(c.fullName) IN :names)""")
    List<Customer> findMatching(@Param("companyId") long companyId, @Param("taxIds") Collection<String> taxIds,
        @Param("names") Collection<String> names);

    /** Until the end of the transaction: two imports with the same key run one after the other. */
    @Query(value = "SELECT CAST(pg_advisory_xact_lock(hashtextextended(:key, 0)) AS text)", nativeQuery = true)
    String lock(@Param("key") String key);

    Optional<Customer> findByCompanyIdAndId(long companyId, UUID id);

    /** {@code FOR UPDATE}: two simultaneous edits are serialized and the second one sees the new version (409). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM Customer c WHERE c.companyId = :companyId AND c.id = :id")
    Optional<Customer> findByCompanyIdAndIdForUpdate(@Param("companyId") long companyId, @Param("id") UUID id);
}
