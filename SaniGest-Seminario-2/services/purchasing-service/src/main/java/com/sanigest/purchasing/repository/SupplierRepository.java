package com.sanigest.purchasing.repository;

import com.sanigest.purchasing.entity.Supplier;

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
 * Todas las consultas reciben {@code companyId}: autorizar no sustituye el filtro por empresa. Las búsquedas con
 * {@link JpaSpecificationExecutor} parten de {@link SupplierSpecifications}, que siempre lo incluye.
 */
public interface SupplierRepository extends JpaRepository<Supplier, UUID>, JpaSpecificationExecutor<Supplier> {

    boolean existsByCompanyIdAndTaxId(long companyId, String taxId);

    /** Otro proveedor de la empresa con ese documento: conservar el propio no es un duplicado. */
    boolean existsByCompanyIdAndTaxIdAndIdNot(long companyId, String taxId, UUID id);

    Optional<Supplier> findByCompanyIdAndId(long companyId, UUID id);

    List<Supplier> findByCompanyIdAndTaxIdIn(long companyId, Collection<String> taxIds);

    List<Supplier> findByCompanyIdAndIdIn(long companyId, Collection<UUID> ids);

    /** @param names en minúsculas */
    @Query("""
        SELECT s FROM Supplier s WHERE s.companyId = :companyId
          AND (s.taxId IN :taxIds OR LOWER(s.name) IN :names)""")
    List<Supplier> findMatching(@Param("companyId") long companyId, @Param("taxIds") Collection<String> taxIds,
        @Param("names") Collection<String> names);

    /** {@code FOR UPDATE}: dos ediciones simultáneas se serializan y la segunda ve la versión nueva (409). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM Supplier s WHERE s.companyId = :companyId AND s.id = :id")
    Optional<Supplier> findByCompanyIdAndIdForUpdate(@Param("companyId") long companyId, @Param("id") UUID id);
}
