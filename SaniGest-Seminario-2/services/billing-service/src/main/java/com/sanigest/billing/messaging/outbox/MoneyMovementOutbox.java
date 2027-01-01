package com.sanigest.billing.messaging.outbox;

import com.sanigest.billing.entity.ManualMovement;
import com.sanigest.contract.billing.event.MoneyMovementEvent;
import com.sanigest.contract.billing.event.SaleRecordedEvent;
import com.sanigest.outbox.dtos.OutboxMessage;
import com.sanigest.outbox.service.OutboxWriter;

import java.math.RoundingMode;
import java.time.Clock;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Records in the outbox, within the transaction that saves it, a manual movement or its voiding ({@link MoneyMovementEvent}),
 * for accounting.
 */
@Component
public class MoneyMovementOutbox {

    private final OutboxWriter outbox;
    private final Clock clock;
    private final String topic;

    public MoneyMovementOutbox(OutboxWriter outbox, Clock clock,
            @Value("${billing.events.money-movements-topic:" + MoneyMovementEvent.DEFAULT_TOPIC + "}") String topic) {
        this.outbox = outbox;
        this.clock = clock;
        this.topic = topic;
    }

    /** Call it within the transaction that records {@code movement}. */
    public void appendRecorded(ManualMovement movement) {
        append(MoneyMovementEvent.recorded(clock.instant(), toData(movement)));
    }

    /** Call it within the transaction that voids {@code movement}. */
    public void appendVoided(ManualMovement movement) {
        if (!movement.isVoided()) throw new IllegalArgumentException("The movement is not voided");
        append(MoneyMovementEvent.voided(clock.instant(), toData(movement)));
    }

    private void append(MoneyMovementEvent event) {
        outbox.append(new OutboxMessage(event.eventId(), event.eventType(), event.eventVersion(), event.aggregateType(),
            event.aggregateId(), topic, event.partitionKey(), event));
    }

    private static MoneyMovementEvent.Data toData(ManualMovement movement) {
        return new MoneyMovementEvent.Data(movement.getId(), movement.getCompanyId(), movement.getNumber(),
            MoneyMovementEvent.Type.valueOf(movement.getType().name()),
            movement.getCategory() == null ? null : movement.getCategory().name(), movement.getDate().toString(),
            movement.getAmount().setScale(2, RoundingMode.UNNECESSARY).toPlainString(), movement.getAccountId(),
            movement.getDestinationAccountId(), movement.getMethod() == null ? null
                : SaleRecordedEvent.PaymentMethod.valueOf(movement.getMethod().name()),
            movement.getCreatedBy(), movement.getTaxType() == null ? null
                : MoneyMovementEvent.TaxType.valueOf(movement.getTaxType().name()));
    }
}
