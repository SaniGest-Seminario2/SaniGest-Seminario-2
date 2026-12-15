package com.sanigest.company.repository;

import com.sanigest.company.entity.AuditEvent;
import com.sanigest.company.enums.AuditAction;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/** Solo inserción y consulta. El trigger de {@code db/audit-events.sql} impide modificar o borrar filas. */
public interface AuditEventRepository extends JpaRepository<AuditEvent, UUID> {

    List<AuditEvent> findByCompanyIdOrderByOccurredAtAsc(Long companyId);

    List<AuditEvent> findByCompanyIdAndActionOrderByOccurredAtAsc(Long companyId, AuditAction action);
}
