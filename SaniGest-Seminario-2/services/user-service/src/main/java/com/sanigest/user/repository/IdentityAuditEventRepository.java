package com.sanigest.user.repository;

import com.sanigest.user.entity.IdentityAuditEvent;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface IdentityAuditEventRepository extends JpaRepository<IdentityAuditEvent, UUID> {

    List<IdentityAuditEvent> findByUserIdOrderByOccurredAtAsc(UUID userId);
}
