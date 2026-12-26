package com.sanigest.purchasing.messaging;

import com.sanigest.contract.purchasing.event.PurchaseRecordedEvent;
import com.sanigest.contract.purchasing.event.SupplierPaymentRegisteredEvent;
import com.sanigest.outbox.OutboxMessage;
import com.sanigest.outbox.OutboxWriter;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.entity.SupplierNote;
import com.sanigest.purchasing.entity.SupplierPayment;
import com.sanigest.purchasing.enums.SupplierPaymentMethod;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Registra en el outbox, dentro de la transacción que guarda el pago o la compra de contado, el egreso para "Ingresos y egresos"
 * ({@link SupplierPaymentRegisteredEvent}), sin lo retenido: ese dinero no salió. Billing Service lo consume de forma asíncrona: el pago no depende de él.
 */
@Component
public class SupplierPaymentOutbox {

    private final OutboxWriter outbox;
    private final Clock clock;
    private final String topic;

    public SupplierPaymentOutbox(OutboxWriter outbox, Clock clock,
            @Value("${purchasing.events.supplier-payments-topic:" + SupplierPaymentRegisteredEvent.DEFAULT_TOPIC + "}")
            String topic) {
        this.outbox = outbox;
        this.clock = clock;
        this.topic = topic;
    }

    /** Llamar dentro de la transacción que registra {@code payment}, después del flush. */
    public void registered(SupplierPayment payment, Purchase purchase) {
        if (!payment.getPurchaseId().equals(purchase.getId())) {
            throw new IllegalArgumentException("El pago no es de ese registro");
        }
        append(new SupplierPaymentRegisteredEvent.Data(payment.getId(), payment.getCompanyId(),
            payment.getNumber(), purchase.getId(), purchase.getNumber(),
            PurchaseRecordedEvent.Type.valueOf(purchase.getType().name()), purchase.getConcept(),
            name(purchase.getExpenseCategory()), name(purchase.getAssetCategory()), purchase.getSupplierName(),
            payment.getPaymentDate().toString(), method(payment.getMethod()), money(payment.getPaidOut()),
            payment.getReference(), payment.getNotes(), payment.getCreatedByName(), payment.getCreatedAt(),
            payment.getAccountId(), null));
    }

    /** Igual, para un registro de contado ({@link Purchase#isPaidInCash()}): su fecha es la del documento. */
    public void paidInCash(Purchase purchase) {
        if (!purchase.isPaidInCash()) {
            throw new IllegalArgumentException("El registro no es de contado");
        }
        // Las notas de una compra admiten más texto que las de un pago: se consultan en la compra.
        append(new SupplierPaymentRegisteredEvent.Data(purchase.getId(), purchase.getCompanyId(),
            purchase.getNumber(), purchase.getId(), purchase.getNumber(),
            PurchaseRecordedEvent.Type.valueOf(purchase.getType().name()), purchase.getConcept(),
            name(purchase.getExpenseCategory()), name(purchase.getAssetCategory()), purchase.getSupplierName(),
            purchase.getDocumentDate().toString(), method(purchase.getPaymentMethod()),
            money(purchase.getTotal().subtract(purchase.getCashWithholding().getTotal())),
            purchase.getPaymentReference(), null, null, purchase.getCreatedAt(), purchase.getPaymentAccountId(), null));
    }

    /** Dinero que movió una nota de proveedor. Llamar dentro de la transacción que la registra. */
    public void settled(SupplierNote note, Purchase purchase) {
        append(new SupplierPaymentRegisteredEvent.Data(note.getId(), note.getCompanyId(), note.getNumber(),
            purchase.getId(), purchase.getNumber(), PurchaseRecordedEvent.Type.valueOf(purchase.getType().name()),
            purchase.getConcept(), name(purchase.getExpenseCategory()), name(purchase.getAssetCategory()),
            purchase.getSupplierName(), note.getNoteDate().toString(), method(note.getPaymentMethod()),
            money(note.getSettled()), note.getPaymentReference(), note.getReason(), note.getCreatedByName(),
            note.getCreatedAt(), note.getPaymentAccountId(),
            SupplierPaymentRegisteredEvent.NoteKind.valueOf(note.getKind().name())));
    }

    private void append(SupplierPaymentRegisteredEvent.Data data) {
        var event = SupplierPaymentRegisteredEvent.of(clock.instant(), data);
        outbox.append(new OutboxMessage(event.eventId(), event.eventType(), event.eventVersion(),
            event.aggregateType(), event.aggregateId(), topic, event.partitionKey(), event));
    }

    private static SupplierPaymentRegisteredEvent.Method method(SupplierPaymentMethod value) {
        return value == null ? null : SupplierPaymentRegisteredEvent.Method.valueOf(value.name());
    }

    private static String money(BigDecimal value) {
        return value.setScale(2, RoundingMode.UNNECESSARY).toPlainString();
    }

    private static String name(Enum<?> value) {
        return value == null ? null : value.name();
    }
}
