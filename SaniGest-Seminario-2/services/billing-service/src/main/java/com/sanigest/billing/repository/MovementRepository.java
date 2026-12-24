package com.sanigest.billing.repository;

import com.sanigest.billing.entity.Movement;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.repository.Repository;

/** Solo lectura. Todas las consultas reciben {@code companyId}: autorizar no sustituye el filtro por empresa. */
public interface MovementRepository extends Repository<Movement, UUID>, JpaSpecificationExecutor<Movement> {

    Optional<Movement> findByCompanyIdAndId(long companyId, UUID id);
}
