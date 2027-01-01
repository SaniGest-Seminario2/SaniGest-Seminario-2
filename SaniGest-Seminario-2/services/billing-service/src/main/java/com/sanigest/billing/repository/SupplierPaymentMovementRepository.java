package com.sanigest.billing.repository;

import com.sanigest.billing.enums.category.MovementCategory;
import com.sanigest.contract.purchasing.event.SupplierPaymentRegisteredEvent;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Local copy of the money that Purchasing Service moved ({@code supplier_payment_movements}) and the messages that could not be
 * read ({@code rejected_movement_messages}). Rows are only added.
 */
@Repository
@Transactional(propagation = Propagation.MANDATORY)
public class SupplierPaymentMovementRepository {

    private final JdbcClient jdbc;

    public SupplierPaymentMovementRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * An account that does not belong to the company is stored as {@code null} (unspecified).
     *
     * @param concept {@code null} if nobody wrote it
     * @return {@code false} if the payment was already recorded
     */
    public boolean add(SupplierPaymentRegisteredEvent.Data data, MovementCategory category, String concept, Instant now) {
        return jdbc.sql("""
                INSERT INTO supplier_payment_movements (payment_id, company_id, number, payment_date, concept, source_number, category,
                    method, account_id, amount, supplier_name, reference, notes, purchase_id, created_by_name, created_at, received_at,
                    note_kind)
                VALUES (:id, :companyId, :number, :date, :concept, :source, :category, :method,
                    (SELECT a.id FROM money_accounts a WHERE a.id = :accountId AND a.company_id = :companyId), :amount,
                    :supplier, :reference, :notes, :purchaseId, :createdBy, :createdAt, :now, :noteKind)
                ON CONFLICT (payment_id) DO NOTHING
                """)
            .param("id", data.paymentId())
            .param("companyId", data.companyId())
            .param("number", data.number())
            .param("date", LocalDate.parse(data.paymentDate()))
            .param("concept", concept)
            .param("source", data.purchaseNumber())
            .param("category", category.name())
            .param("method", data.method() == null ? null : data.method().name())
            .param("accountId", data.accountId())
            .param("amount", new BigDecimal(data.amount()))
            .param("supplier", data.supplierName())
            .param("reference", data.reference())
            .param("notes", data.notes())
            .param("purchaseId", data.purchaseId())
            .param("createdBy", data.createdByName())
            .param("createdAt", toUtc(data.createdAt()))
            .param("now", toUtc(now))
            .param("noteKind", data.noteKind() == null ? null : data.noteKind().name())
            .update() == 1;
    }

    /** Stores the coordinates of an invalid message for review. Repeating it does nothing. */
    public void reject(String topic, int partition, long offset, String eventId, String reason, Instant now) {
        jdbc.sql("""
                INSERT INTO rejected_movement_messages (topic, partition_no, kafka_offset, event_id, reason, received_at)
                VALUES (:topic, :partition, :offset, :eventId, :reason, :now)
                ON CONFLICT DO NOTHING
                """)
            .param("topic", topic)
            .param("partition", partition)
            .param("offset", offset)
            .param("eventId", eventId == null || eventId.length() > 100 ? null : eventId)
            .param("reason", reason)
            .param("now", toUtc(now))
            .update();
    }

    private static OffsetDateTime toUtc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
