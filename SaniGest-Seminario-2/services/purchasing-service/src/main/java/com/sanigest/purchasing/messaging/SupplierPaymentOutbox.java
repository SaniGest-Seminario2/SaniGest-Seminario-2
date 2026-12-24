package com.sanigest.purchasing.messaging;

import com.sanigest.contract.purchasing.event.PurchaseRecordedEvent;
import com.sanigest.contract.purchasing.event.SupplierPaymentRegisteredEvent;
import com.sanigest.outbox.OutboxMessage;
import com.sanigest.outbox.OutboxWriter;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.entity.SupplierPayment;

import java.math.RoundingMode;
import java.time.Clock;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Registra en el outbox, dentro de la transacción que guarda el pago, el egreso para "Ingresos y egresos"
 * ({@link SupplierPaymentRegisteredEvent}). Billing Service lo consume de forma asíncrona: el pago no depende de él.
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
        var data = new SupplierPaymentRegisteredEvent.Data(payment.getId(), payment.getCompanyId(),
            payment.getNumber(), purchase.getId(), purchase.getNumber(),
            PurchaseRecordedEvent.Type.valueOf(purchase.getType().name()), purchase.getConcept(),
            name(purchase.getExpenseCategory()), name(purchase.getAssetCategory()), purchase.getSupplierName(),
            payment.getPaymentDate().toString(),
            SupplierPaymentRegisteredEvent.Method.valueOf(payment.getMethod().name()),
            payment.getAmount().setScale(2, RoundingMode.UNNECESSARY).toPlainString(), payment.getReference(),
            payment.getNotes(), payment.getCreatedByName(), payment.getCreatedAt());
        var event = SupplierPaymentRegisteredEvent.of(clock.instant(), data);
        outbox.append(new OutboxMessage(event.eventId(), event.eventType(), event.eventVersion(),
            SupplierPaymentRegisteredEvent.AGGREGATE_TYPE, event.aggregateId(), topic, event.partitionKey(), event));
    }

    private static String name(Enum<?> value) {
        return value == null ? null : value.name();
    }
}
