package com.sanigest.purchasing.repository;

import com.sanigest.purchasing.entity.Supplier;
import com.sanigest.purchasing.utils.specification.SupplierSpecifications;

import jakarta.persistence.LockModeType;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * All queries receive {@code companyId}: authorizing does not replace the filter by company. The searches with
 * {@link JpaSpecificationExecutor} start from {@link SupplierSpecifications}, which always includes it.
 */
public interface SupplierRepository extends JpaRepository<Supplier, UUID>, JpaSpecificationExecutor<Supplier> {

    boolean existsByCompanyIdAndTaxId(long companyId, String taxId);

    /** Another supplier of the company with that document: keeping one's own is not a duplicate. */
    boolean existsByCompanyIdAndTaxIdAndIdNot(long companyId, String taxId, UUID id);

    Optional<Supplier> findByCompanyIdAndId(long companyId, UUID id);

    List<Supplier> findByCompanyIdAndTaxIdIn(long companyId, Collection<String> taxIds);

    List<Supplier> findByCompanyIdAndIdIn(long companyId, Collection<UUID> ids);

    /** @param names in lowercase */
    @Query("""
        SELECT s FROM Supplier s WHERE s.companyId = :companyId
          AND (s.taxId IN :taxIds OR LOWER(s.name) IN :names)""")
    List<Supplier> findMatching(@Param("companyId") long companyId, @Param("taxIds") Collection<String> taxIds,
        @Param("names") Collection<String> names);

    /** {@code FOR UPDATE}: two simultaneous edits are serialized and the second one sees the new version (409). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM Supplier s WHERE s.companyId = :companyId AND s.id = :id")
    Optional<Supplier> findByCompanyIdAndIdForUpdate(@Param("companyId") long companyId, @Param("id") UUID id);
}
