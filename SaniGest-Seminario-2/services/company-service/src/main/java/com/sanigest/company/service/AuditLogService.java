package com.sanigest.company.service;

import com.sanigest.company.dtos.query.AuditLogQuery;
import com.sanigest.company.dtos.view.AuditLogEntry;
import com.sanigest.company.enums.permission.CompanyPermission;
import com.sanigest.company.policy.AuditRangePolicy;
import com.sanigest.company.repository.AuditLogRepository;
import com.sanigest.contract.audit.event.DocumentAuditedEvent;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.paging.PageResult;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Audit log that the company reads: what people did to its documents, which every service sends over Kafka, and to the company
 * itself, which {@link AuditService} writes. Nothing is ever edited or deleted.
 */
@Service
public class AuditLogService {

    private static final ZoneId ZONE = ZoneId.of("America/Santo_Domingo");

    private final AuditLogRepository log;
    private final CompanyAuthorizationService authorization;
    private final Clock clock;

    public AuditLogService(AuditLogRepository log, CompanyAuthorizationService authorization, Clock clock) {
        this.log = log;
        this.authorization = authorization;
        this.clock = clock;
    }

    /** @return {@code false} if the event was already recorded */
    @Transactional
    public boolean record(DocumentAuditedEvent event) {
        return log.add(event);
    }

    /** Stores the coordinates of an invalid message for review. */
    @Transactional
    public void quarantineMessage(String topic, int partition, long offset, String eventId, String reason) {
        log.reject(topic, partition, offset, eventId, reason, clock.instant());
    }

    /** Without the names of the people. Without days, the last year; of one document, everything. */
    @Transactional(readOnly = true)
    public PageResult<AuditLogEntry> list(Long companyId, UUID actorId, AuditLogQuery query) {
        authorization.requirePermission(companyId, actorId, CompanyPermission.AUDIT_READ);
        if (query.documentId() != null && query.from() == null && query.to() == null) {
            return log.find(companyId, query, null, null);
        }
        LocalDate to = query.to() == null ? LocalDate.now(clock.withZone(ZONE)) : query.to();
        LocalDate from = query.from() == null ? AuditRangePolicy.defaultStart(to) : query.from();
        AuditRangePolicy.findViolation(from, to).ifPresent(violation -> {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, violation);
        });
        return log.find(companyId, query, from.atStartOfDay(ZONE).toInstant(), to.plusDays(1).atStartOfDay(ZONE).toInstant());
    }
}
