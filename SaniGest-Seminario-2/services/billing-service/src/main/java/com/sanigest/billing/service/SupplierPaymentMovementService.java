package com.sanigest.billing.service;

import com.sanigest.contract.purchasing.event.PurchaseRecordedEvent;
import com.sanigest.contract.purchasing.event.SupplierPaymentRegisteredEvent;
import com.sanigest.contract.purchasing.event.SupplierPaymentRegisteredEvent.NoteKind;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Copia local de los pagos a proveedores, las compras de contado y el dinero que mueven las notas de proveedores
 * ({@code supplier_payment_movements}), que son de Purchasing Service y llegan por Kafka. Purchasing no comprueba la cuenta: una que no es de la empresa se guarda como
 * {@code null} (sin especificar). Un pago es inmutable: la clave primaria {@code payment_id} descarta las reentregas.
 */
@Service
public class SupplierPaymentMovementService {

    static final String PURCHASE = "Compras de mercancía";
    static final String OTHER_EXPENSE = "Otros gastos";
    static final String OTHER_ASSET = "Otros activos";
    /** Etiquetas de {@code ExpenseCategory} de Purchasing Service, como en la pantalla de compras. */
    static final Map<String, String> EXPENSES = Map.of("ELECTRICITY", "Electricidad", "RENT", "Alquiler",
        "TELECOM", "Internet y telefonía", "TRANSPORT", "Transporte", "MAINTENANCE", "Mantenimiento",
        "ADVERTISING", "Publicidad", "PROFESSIONAL_SERVICES", "Servicios profesionales", "OTHER", OTHER_EXPENSE);
    /** Etiquetas de {@code AssetCategory}. */
    static final Map<String, String> ASSETS = Map.of("IT_EQUIPMENT", "Equipos informáticos",
        "FURNITURE", "Mobiliario", "MACHINERY", "Maquinaria", "VEHICLES", "Vehículos", "OTHER", OTHER_ASSET);

    /** Dinero que un proveedor devuelve con una nota de crédito; el de un activo es de inversión en el flujo de efectivo. */
    static final String REFUND = "Devoluciones de proveedores";
    public static final String ASSET_REFUND = "Devoluciones de activos";

    private final JdbcClient jdbc;
    private final Clock clock;

    public SupplierPaymentMovementService(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** @return {@code false} si el pago ya estaba registrado */
    @Transactional
    public boolean apply(SupplierPaymentRegisteredEvent event) {
        var data = event.data();
        String concept = data.noteKind() != null
            ? (data.noteKind() == NoteKind.CREDIT ? "Devolución de " : "Nota de débito de ") + data.purchaseNumber()
            : data.concept() == null || data.concept().isBlank()
            ? "Pago de " + data.purchaseNumber() : data.concept();
        return jdbc.sql("""
                INSERT INTO supplier_payment_movements (payment_id, company_id, number, payment_date, concept, category,
                    method, account_id, amount, supplier_name, reference, notes, purchase_id, created_by_name, created_at, received_at,
                    note_kind)
                VALUES (:id, :companyId, :number, :date, :concept, :category, :method,
                    (SELECT a.id FROM money_accounts a WHERE a.id = :accountId AND a.company_id = :companyId), :amount,
                    :supplier, :reference, :notes, :purchaseId, :createdBy, :createdAt, :now, :noteKind)
                ON CONFLICT (payment_id) DO NOTHING
                """)
            .param("id", data.paymentId())
            .param("companyId", data.companyId())
            .param("number", data.number())
            .param("date", LocalDate.parse(data.paymentDate()))
            .param("concept", concept)
            .param("category", category(data))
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

    /** Una categoría desconocida (más nueva que este servicio) se agrupa en "Otros". */
    static String category(SupplierPaymentRegisteredEvent.Data data) {
        if (data.noteKind() == NoteKind.CREDIT) {
            return data.purchaseType() == PurchaseRecordedEvent.Type.ASSET ? ASSET_REFUND : REFUND;
        }
        return switch (data.purchaseType()) {
            case PURCHASE -> PURCHASE;
            case EXPENSE -> EXPENSES.getOrDefault(String.valueOf(data.expenseCategory()), OTHER_EXPENSE);
            case ASSET -> ASSETS.getOrDefault(String.valueOf(data.assetCategory()), OTHER_ASSET);
        };
    }

    /** Guarda las coordenadas de un mensaje inválido para revisión. Repetirlo no hace nada. */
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
