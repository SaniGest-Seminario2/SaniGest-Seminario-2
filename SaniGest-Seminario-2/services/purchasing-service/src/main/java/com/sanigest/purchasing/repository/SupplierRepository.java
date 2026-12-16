package com.sanigest.purchasing.repository;

import com.sanigest.purchasing.entity.Supplier;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

/**
 * Todas las consultas reciben {@code companyId}: autorizar no sustituye el filtro por empresa. Las búsquedas con
 * {@link JpaSpecificationExecutor} parten de {@link SupplierSpecifications}, que siempre lo incluye.
 */
public interface SupplierRepository extends JpaRepository<Supplier, UUID>, JpaSpecificationExecutor<Supplier> {

    boolean existsByCompanyIdAndTaxId(long companyId, String taxId);
}
