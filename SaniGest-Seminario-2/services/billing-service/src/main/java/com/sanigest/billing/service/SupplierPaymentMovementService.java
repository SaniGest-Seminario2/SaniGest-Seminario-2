package com.sanigest.billing.service;

import com.sanigest.billing.enums.MovementCategory;
import com.sanigest.contract.purchasing.event.PurchaseRecordedEvent;
import com.sanigest.contract.purchasing.event.SupplierPaymentRegisteredEvent;
import com.sanigest.contract.purchasing.event.SupplierPaymentRegisteredEvent.NoteKind;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.EnumSet;
import java.util.Set;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Local copy of the supplier payments, the cash purchases and the money moved by supplier notes
 * ({@code supplier_payment_movements}), which belong to Purchasing Service and arrive over Kafka. Purchasing does not check the account: one that does not belong to
 * the company is stored as {@code null} (unspecified). A payment is immutable: the primary key {@code payment_id} discards redeliveries.
 */
@Service
public class SupplierPaymentMovementService {

    /** Those of Purchasing Service's {@code ExpenseCategory} and {@code AssetCategory}, with the same name. */
    static final Set<MovementCategory> EXPENSES = EnumSet.range(MovementCategory.ELECTRICITY,
        MovementCategory.PROFESSIONAL_SERVICES);
    static final Set<MovementCategory> ASSETS = EnumSet.range(MovementCategory.IT_EQUIPMENT, MovementCategory.VEHICLES);

    private final JdbcClient jdbc;
    private final Clock clock;

    public SupplierPaymentMovementService(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** @return {@code false} if the payment was already recorded */
    @Transactional
    public boolean apply(SupplierPaymentRegisteredEvent event) {
        var data = event.data();
        // What nobody wrote is said by the category of the movement and the number of the purchase.
        String concept = data.noteKind() != null || data.concept() == null || data.concept().isBlank() ? null : data.concept();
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
            .param("category", category(data).name())
            .param("method", data.method() == null ? null : data.method().name())
            .param("accountId", data.accountId())
            .param("amount", new BigDecimal(data.amount()))
            .param("supplier", data.supplierName())
            .param("reference", data.reference())
            .param("notes", data.notes())
            .param("purchaseId", data.purchaseId())
            .param("createdBy", data.createdByName())
            .param("createdAt", utc(data.createdAt()))
            .param("now", utc(clock.instant()))
            .param("noteKind", data.noteKind() == null ? null : data.noteKind().name())
            .update() == 1;
    }

    /** An unknown category (newer than this service), like the other ones, is grouped under the rest. */
    static MovementCategory category(SupplierPaymentRegisteredEvent.Data data) {
        if (data.noteKind() == NoteKind.CREDIT) {
            return data.purchaseType() == PurchaseRecordedEvent.Type.ASSET ? MovementCategory.ASSET_REFUND
                : MovementCategory.SUPPLIER_REFUND;
        }
        return switch (data.purchaseType()) {
            case PURCHASE -> MovementCategory.GOODS_PURCHASE;
            case EXPENSE -> named(EXPENSES, data.expenseCategory(), MovementCategory.OTHER_OPERATING_EXPENSE);
            case ASSET -> named(ASSETS, data.assetCategory(), MovementCategory.OTHER_ASSET);
        };
    }

    private static MovementCategory named(Set<MovementCategory> known, String name, MovementCategory rest) {
        return known.stream().filter(category -> category.name().equals(name)).findFirst().orElse(rest);
    }

    /** Stores the coordinates of an invalid message for review. Repeating it does nothing. */
    @Transactional
    public void quarantine(String topic, int partition, long offset, String eventId, String reason) {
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
            .param("now", utc(clock.instant()))
            .update();
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
