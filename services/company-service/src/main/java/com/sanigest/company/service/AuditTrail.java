package com.sanigest.company.service;

import com.sanigest.company.entity.AuditEvent;
import com.sanigest.company.enums.AuditAction;
import com.sanigest.company.repository.AuditEventRepository;
import com.sanigest.grpc.CorrelationId;

import java.time.Clock;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Escribe la auditoría de negocio <b>dentro</b> de la transacción del caso de uso ({@link Propagation#MANDATORY}):
 * invocarla sin transacción es un error de programación. La correlación se toma del contexto gRPC
 * ({@link CorrelationId}); el actor y el objetivo los aporta el caso de uso, nunca el cliente.
 */
@Component
public class AuditTrail {

    static final String ACTOR_SERVICE = "company-service";
    static final String SUCCESS = "SUCCESS";

    private final AuditEventRepository events;
    private final Clock clock;

    public AuditTrail(AuditEventRepository events, Clock clock) {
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
