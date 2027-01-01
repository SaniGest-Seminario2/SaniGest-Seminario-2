package com.sanigest.company.repository;

import com.sanigest.company.dtos.query.AuditLogQuery;
import com.sanigest.company.dtos.view.AuditLogEntry;
import com.sanigest.company.dtos.view.AuditLogEntry.Change;
import com.sanigest.company.mappers.AuditDetailsMapper;
import com.sanigest.contract.audit.event.DocumentAuditedEvent;
import com.sanigest.paging.PageResult;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import tools.jackson.databind.json.JsonMapper;

/**
 * Audit log of a company: what was done to its documents ({@code document_audit_events}) and to the company itself
 * ({@code audit_events}), read together and never copied from one to the other.
 */
@Repository
public class AuditLogRepository {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final JdbcClient jdbc;

    public AuditLogRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** @return {@code false} if the event was already stored */
    public boolean add(DocumentAuditedEvent event) {
        var data = event.data();
        return jdbc.sql("""
                INSERT INTO document_audit_events (event_id, company_id, actor_user_id, action, document_type, document_id,
                                                   document_number, occurred_at, reason, changes, omitted_changes)
                VALUES (:eventId, :companyId, :actorUserId, :action, :documentType, :documentId, :documentNumber, :occurredAt,
                        :reason, CAST(:changes AS JSONB), :omittedChanges)
                ON CONFLICT (event_id) DO NOTHING""")
            .param("eventId", event.eventId()).param("companyId", data.companyId()).param("actorUserId", data.actorUserId())
            .param("action", data.action().name()).param("documentType", data.documentType().name())
            .param("documentId", data.documentId()).param("documentNumber", data.documentNumber())
            .param("occurredAt", Timestamp.from(event.occurredAt())).param("reason", data.reason())
            .param("changes", JSON.writeValueAsString(data.changes())).param("omittedChanges", data.omittedChanges())
            .update() == 1;
    }

    /** Coordinates of an invalid message. Repeating it does nothing. */
    public void reject(String topic, int partition, long offset, String eventId, String reason, Instant now) {
        jdbc.sql("""
                INSERT INTO rejected_audit_messages (topic, partition_no, kafka_offset, event_id, reason, received_at)
                VALUES (:topic, :partition, :offset, :eventId, :reason, :now)
                ON CONFLICT DO NOTHING""")
            .param("topic", topic).param("partition", partition).param("offset", offset)
            .param("eventId", eventId == null || eventId.length() <= 100 ? eventId : eventId.substring(0, 100))
            .param("reason", reason).param("now", Timestamp.from(now)).update();
    }

    /**
     * Newest first, without the names of the people.
     *
     * @param from  {@code null} = from the beginning
     * @param until not included; {@code null} = until now
     */
    public PageResult<AuditLogEntry> find(Long companyId, AuditLogQuery query, Instant from, Instant until) {
        var params = new HashMap<String, Object>();
        params.put("companyId", companyId);
        var filters = new StringBuilder("company_id = :companyId");
        addFilter(filters, params, "occurred_at >= :from", "from", from == null ? null : Timestamp.from(from));
        addFilter(filters, params, "occurred_at < :until", "until", until == null ? null : Timestamp.from(until));
        addFilter(filters, params, "actor_user_id = :actorUserId", "actorUserId", query.actorUserId());
        addFilter(filters, params, "action = :action", "action", query.action());
        var ofDocuments = new StringBuilder(filters);
        addFilter(ofDocuments, params, "document_type = :documentType", "documentType", query.documentType());
        addFilter(ofDocuments, params, "document_id = :documentId", "documentId", query.documentId());
        var ofCompany = new StringBuilder(filters);
        addFilter(ofCompany, params, "target_type = :documentType", "documentType", query.documentType());
        addFilter(ofCompany, params, "target_id = :documentId", "documentId", query.documentId());

        long total = jdbc.sql("SELECT (SELECT COUNT(*) FROM document_audit_events WHERE " + ofDocuments
            + ") + (SELECT COUNT(*) FROM audit_events WHERE " + ofCompany + ")").params(params).query(Long.class).single();
        var page = query.page();
        var items = jdbc.sql("""
                SELECT event_id AS id, occurred_at, actor_user_id, action, document_type, document_id, document_number,
                       CAST(NULL AS UUID) AS target_user_id, reason, CAST(changes AS TEXT) AS changes, omitted_changes,
                       CAST(NULL AS TEXT) AS details, arrival
                FROM document_audit_events WHERE %s
                UNION ALL
                SELECT id, occurred_at, actor_user_id, action, target_type, target_id, NULL, target_user_id, NULL, NULL, 0,
                       details, 0
                FROM audit_events WHERE %s
                ORDER BY occurred_at DESC, arrival DESC, id
                LIMIT :limit OFFSET :offset""".formatted(ofDocuments, ofCompany))
            .params(params).param("limit", page.size()).param("offset", (long) page.page() * page.size())
            .query(AuditLogRepository::toEntry).list();
        return new PageResult<>(items, page.page(), page.size(), total,
            Math.toIntExact((total + page.size() - 1) / page.size()));
    }

    private static void addFilter(StringBuilder filters, Map<String, Object> params, String condition, String name,
            Object value) {
        if (value == null) return;
        filters.append(" AND ").append(condition);
        params.put(name, value);
    }

    private static AuditLogEntry toEntry(ResultSet row, int rowNumber) throws SQLException {
        String changes = row.getString("changes");
        return new AuditLogEntry(row.getObject("id", UUID.class), row.getTimestamp("occurred_at").toInstant(),
            row.getObject("actor_user_id", UUID.class), null, row.getString("action"), row.getString("document_type"),
            row.getString("document_id"), row.getString("document_number"), row.getObject("target_user_id", UUID.class), null,
            row.getString("reason"), changes == null ? AuditDetailsMapper.toChanges(row.getString("details"))
                : List.of(JSON.readValue(changes, Change[].class)), row.getInt("omitted_changes"));
    }
}
