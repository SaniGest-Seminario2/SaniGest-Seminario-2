package com.sanigest.company.repository;

import com.sanigest.company.entity.AuditEvent;
import com.sanigest.company.enums.action.AuditAction;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/** Insert and query only. The {@code trg_audit_events_immutable} trigger prevents modifying or deleting rows. */
public interface AuditEventRepository extends JpaRepository<AuditEvent, UUID> {

    List<AuditEvent> findByCompanyIdOrderByOccurredAtAsc(Long companyId);

    List<AuditEvent> findByCompanyIdAndActionOrderByOccurredAtAsc(Long companyId, AuditAction action);
}
