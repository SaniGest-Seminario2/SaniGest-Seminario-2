package com.sanigest.purchasing.repository;

import com.sanigest.purchasing.entity.Supplier;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/** Todas las consultas reciben {@code companyId}: autorizar no sustituye el filtro por empresa. */
public interface SupplierRepository extends JpaRepository<Supplier, UUID> {

    boolean existsByCompanyIdAndTaxId(long companyId, String taxId);
}
