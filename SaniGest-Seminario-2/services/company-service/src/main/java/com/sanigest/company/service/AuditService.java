package com.sanigest.company.service;

import com.sanigest.company.entity.AuditEvent;
import com.sanigest.company.enums.action.AuditAction;
import com.sanigest.company.repository.AuditEventRepository;
import com.sanigest.grpc.CorrelationId;

import java.time.Clock;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Writes the business audit <b>within</b> the use case's transaction ({@link Propagation#MANDATORY}): invoking it
 * without a transaction is a programming error. The correlation is taken from the gRPC context
 * ({@link CorrelationId}); the use case provides the actor and the target, never the client.
 */
@Component
public class AuditService {

    static final String ACTOR_SERVICE = "company-service";
    static final String SUCCESS = "SUCCESS";

    private final AuditEventRepository events;
    private final Clock clock;

    public AuditService(AuditEventRepository events, Clock clock) {
        this.events = events;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void record(AuditAction action, UUID actorUserId, Long companyId, UUID targetUserId, String targetType,
            Object targetId, String details) {
        events.save(new AuditEvent(UUID.randomUUID(), clock.instant(), action, SUCCESS, actorUserId, ACTOR_SERVICE,
            companyId, targetUserId, targetType, targetId == null ? null : targetId.toString(), CorrelationId.current(),
            details));
    }
}
