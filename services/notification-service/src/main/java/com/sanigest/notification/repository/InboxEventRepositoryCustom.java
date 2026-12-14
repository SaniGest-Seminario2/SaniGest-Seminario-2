package com.sanigest.notification.repository;

import java.time.Instant;
import java.util.UUID;
import com.sanigest.notification.entity.InboxEvent;

/** Operaciones atómicas del Inbox con SQL explícito. Requieren una transacción activa. */
public interface InboxEventRepositoryCustom {

    /**
     * {@code INSERT … ON CONFLICT (consumer_name, event_id) DO NOTHING}. No aborta la transacción ante un
     * duplicado (no hay excepción de unicidad que capturar). Si otra transacción concurrente insertó el mismo
     * evento y aún no confirmó, PostgreSQL espera a que termine.
     *
     * @return {@code true} si se insertó; {@code false} si ya existía
     */
    boolean insertIfAbsent(InboxEvent event);

    /** RECEIVED → PROCESSED. @return {@code true} si la fila estaba RECEIVED */
    boolean markProcessed(UUID id, Instant now);
}
