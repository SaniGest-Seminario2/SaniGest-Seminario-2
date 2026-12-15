package com.sanigest.company.repository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import com.sanigest.company.entity.OutboxEvent;
import com.sanigest.company.enums.OutboxStatus;

public interface OutboxEventRepository extends JpaRepository<OutboxEvent, UUID>, OutboxEventRepositoryCustom {

    /** Lote acotado de eventos con el estado dado cuyo siguiente intento ya llegó. Para consultas y diagnóstico; el publicador reclama con {@link #claim}. */
    List<OutboxEvent> findByStatusAndNextAttemptAtLessThanEqual(OutboxStatus status, Instant now, Pageable pageable);

    /** Eventos de un agregado (pocos por agregado), del más antiguo al más reciente. */
    List<OutboxEvent> findByAggregateTypeAndAggregateIdOrderByCreatedAtAsc(String aggregateType, String aggregateId);
}
